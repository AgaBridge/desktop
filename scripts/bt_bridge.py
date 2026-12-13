#!/usr/bin/env python3
"""
Linux BlueZ D-Bus ProfileManager1 uzerinden AgaBridge RFCOMM SPP profili kaydeder
ve gelen Bluetooth baglantilarini yerel 127.0.0.1:<tcp_port> sunucusuna kopruler.
"""
import errno
import os
import select
import signal
import socket
import sys
import threading

import dbus
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib


PROFILE_PATH = f"/agabridge/rfcomm/profile_{os.getpid()}"


def close_socket_quietly(sock):
    if sock is None:
        return
    try:
        sock.shutdown(socket.SHUT_RDWR)
    except Exception:
        pass
    try:
        sock.close()
    except Exception:
        pass


def send_all_blocking(sock, data, stop_event):
    view = memoryview(data)
    total = len(data)
    sent = 0
    while sent < total and not stop_event.is_set():
        try:
            n = sock.send(view[sent:])
            if n <= 0:
                raise OSError("Soket kapandi")
            sent += n
        except InterruptedError:
            continue
        except BlockingIOError:
            if stop_event.is_set():
                return
            try:
                select.select([], [sock], [], 0.5)
            except Exception:
                raise


def pipe_sockets(src, dst, stop_event, active_conns, conns_lock, device_path):
    try:
        while not stop_event.is_set():
            try:
                data = src.recv(8192)
            except InterruptedError:
                continue
            except BlockingIOError:
                if stop_event.is_set():
                    break
                try:
                    select.select([src], [], [], 0.5)
                except Exception:
                    break
                continue
            except OSError as ex:
                if ex.errno in (errno.EAGAIN, errno.EWOULDBLOCK, errno.EINTR):
                    continue
                break
            if not data:
                break
            send_all_blocking(dst, data, stop_event)
    except Exception:
        pass
    finally:
        stop_event.set()
        close_socket_quietly(src)
        close_socket_quietly(dst)
        with conns_lock:
            entry = active_conns.get(device_path)
            if entry is not None and entry[2] is stop_event:
                active_conns.pop(device_path, None)


class AgaBridgeProfile(dbus.service.Object):
    def __init__(self, bus, path, tcp_port):
        super().__init__(bus, path)
        self.tcp_port = tcp_port
        self.active_conns = {}
        self.conns_lock = threading.Lock()

    @dbus.service.method("org.bluez.Profile1", in_signature="", out_signature="")
    def Release(self):
        with self.conns_lock:
            entries = list(self.active_conns.values())
            self.active_conns.clear()
        for bt_s, tcp_s, stop_ev in entries:
            stop_ev.set()
            close_socket_quietly(bt_s)
            close_socket_quietly(tcp_s)

    @dbus.service.method("org.bluez.Profile1", in_signature="oha{sv}", out_signature="")
    def NewConnection(self, device_path, fd, fd_properties):
        raw_fd = fd.take()
        bt_sock = None
        try:
            bt_sock = socket.fromfd(raw_fd, socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
            try:
                os.set_blocking(bt_sock.fileno(), True)
            except Exception:
                pass
            bt_sock.settimeout(None)
        finally:
            try:
                os.close(raw_fd)
            except Exception:
                pass

        try:
            tcp_sock = socket.create_connection(("127.0.0.1", self.tcp_port), timeout=5.0)
            tcp_sock.settimeout(None)
            tcp_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        except Exception as ex:
            print(f"BT_ERROR:Yerel sunucuya baglanilamadi: {ex}", flush=True)
            close_socket_quietly(bt_sock)
            return

        stop_event = threading.Event()
        with self.conns_lock:
            old_entry = self.active_conns.get(device_path)
            self.active_conns[device_path] = (bt_sock, tcp_sock, stop_event)

        if old_entry is not None:
            old_bt, old_tcp, old_stop = old_entry
            old_stop.set()
            close_socket_quietly(old_bt)
            close_socket_quietly(old_tcp)

        print(f"BT_CLIENT:{device_path}", flush=True)
        t1 = threading.Thread(
            target=pipe_sockets,
            args=(bt_sock, tcp_sock, stop_event, self.active_conns, self.conns_lock, device_path),
            daemon=True,
        )
        t2 = threading.Thread(
            target=pipe_sockets,
            args=(tcp_sock, bt_sock, stop_event, self.active_conns, self.conns_lock, device_path),
            daemon=True,
        )
        t1.start()
        t2.start()

    @dbus.service.method("org.bluez.Profile1", in_signature="o", out_signature="")
    def RequestDisconnection(self, device_path):
        with self.conns_lock:
            entry = self.active_conns.pop(device_path, None)
        if entry is not None:
            bt_s, tcp_s, stop_ev = entry
            stop_ev.set()
            close_socket_quietly(bt_s)
            close_socket_quietly(tcp_s)
        print(f"BT_DISCONNECT:{device_path}", flush=True)


def detect_adapter_info(bus):
    try:
        om = dbus.Interface(bus.get_object("org.bluez", "/"), "org.freedesktop.DBus.ObjectManager")
        objects = om.GetManagedObjects()
        fallback = None
        for _path, ifaces in objects.items():
            adapter = ifaces.get("org.bluez.Adapter1")
            if adapter is not None:
                alias = str(adapter.get("Alias", adapter.get("Name", "Bluetooth")))
                address = str(adapter.get("Address", ""))
                powered = bool(adapter.get("Powered", False))
                if powered and address:
                    return alias, address, True
                if fallback is None and address:
                    fallback = (alias, address, powered)
        if fallback is not None:
            return fallback
    except Exception:
        pass
    return "", "", False


def register_bluez_profile(bus, service_uuid):
    manager = dbus.Interface(
        bus.get_object("org.bluez", "/org/bluez"),
        "org.bluez.ProfileManager1",
    )
    opts = {
        "Role": "server",
        "Name": "AgaBridge",
        "AutoConnect": dbus.Boolean(True),
        "RequireAuthentication": dbus.Boolean(False),
        "RequireAuthorization": dbus.Boolean(False),
    }
    try:
        manager.RegisterProfile(PROFILE_PATH, service_uuid, opts)
        return manager, ""
    except dbus.DBusException as ex:
        err_name = ex.get_dbus_name() or ""
        if "AlreadyExists" in err_name:
            try:
                manager.UnregisterProfile(PROFILE_PATH)
            except Exception:
                pass
            try:
                manager.RegisterProfile(PROFILE_PATH, service_uuid, opts)
                return manager, ""
            except Exception as ex2:
                return None, f"BlueZ profili zaten baska bir ornekte kayitli ({ex2})"
        return None, f"BlueZ profili kaydedilemedi ({ex})"
    except Exception as ex:
        return None, f"BlueZ profili kaydedilemedi ({ex})"


def main():
    if len(sys.argv) < 3:
        print("BT_UNAVAILABLE:Eksik parametre", flush=True)
        sys.exit(1)

    tcp_port = int(sys.argv[1])
    service_uuid = sys.argv[2].strip()

    signal.signal(signal.SIGINT, signal.SIG_DFL)
    dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)

    try:
        bus = dbus.SystemBus()
    except Exception as ex:
        print(f"BT_UNAVAILABLE:D-Bus erisilemedi ({ex})", flush=True)
        sys.exit(2)

    profile = AgaBridgeProfile(bus, PROFILE_PATH, tcp_port)
    state = {"alias": "", "address": "", "powered": False, "manager": None, "registered": False}

    def emit_state():
        if not state["address"]:
            print("BT_UNAVAILABLE:Bluetooth adaptoru bulunamadi", flush=True)
            return
        if not state["registered"]:
            mgr, err = register_bluez_profile(bus, service_uuid)
            if mgr is None:
                print(f"BT_UNAVAILABLE:{err}", flush=True)
                return
            state["manager"] = mgr
            state["registered"] = True
        tag = "ON" if state["powered"] else "OFF"
        print(f"BT_READY:{state['alias']}|{state['address']}|{tag}", flush=True)

    def refresh_adapter():
        alias, address, powered = detect_adapter_info(bus)
        state["alias"] = alias
        state["address"] = address
        state["powered"] = powered
        emit_state()

    def on_properties_changed(interface, changed, _invalidated):
        if interface != "org.bluez.Adapter1":
            return
        updated = False
        if "Powered" in changed:
            state["powered"] = bool(changed["Powered"])
            updated = True
        if "Alias" in changed:
            state["alias"] = str(changed["Alias"])
            updated = True
        if "Address" in changed:
            state["address"] = str(changed["Address"])
            updated = True
        if updated:
            emit_state()

    def on_interfaces_added(_path, interfaces):
        if "org.bluez.Adapter1" in interfaces:
            refresh_adapter()

    def on_interfaces_removed(_path, interfaces):
        if "org.bluez.Adapter1" in interfaces:
            state["registered"] = False
            refresh_adapter()

    def on_bluez_owner_changed(name, _old_owner, new_owner):
        if name != "org.bluez":
            return
        if not new_owner:
            state["registered"] = False
            state["manager"] = None
            state["address"] = ""
            state["powered"] = False
            print("BT_UNAVAILABLE:BlueZ servisi durdu", flush=True)
        else:
            state["registered"] = False
            GLib.timeout_add(500, lambda: (refresh_adapter(), False)[1])

    try:
        bus.add_signal_receiver(
            on_properties_changed,
            dbus_interface="org.freedesktop.DBus.Properties",
            signal_name="PropertiesChanged",
            bus_name="org.bluez",
        )
        bus.add_signal_receiver(
            on_interfaces_added,
            dbus_interface="org.freedesktop.DBus.ObjectManager",
            signal_name="InterfacesAdded",
            bus_name="org.bluez",
        )
        bus.add_signal_receiver(
            on_interfaces_removed,
            dbus_interface="org.freedesktop.DBus.ObjectManager",
            signal_name="InterfacesRemoved",
            bus_name="org.bluez",
        )
        bus.add_signal_receiver(
            on_bluez_owner_changed,
            dbus_interface="org.freedesktop.DBus",
            signal_name="NameOwnerChanged",
            arg0="org.bluez",
        )
    except Exception:
        pass

    loop = GLib.MainLoop()

    def stdin_watch():
        try:
            for raw in sys.stdin:
                if raw.strip() == "QUIT":
                    break
        except Exception:
            pass
        GLib.idle_add(loop.quit)

    threading.Thread(target=stdin_watch, daemon=True).start()

    refresh_adapter()
    try:
        loop.run()
    finally:
        if state["manager"] is not None and state["registered"]:
            try:
                state["manager"].UnregisterProfile(PROFILE_PATH)
            except Exception:
                pass


if __name__ == "__main__":
    main()
