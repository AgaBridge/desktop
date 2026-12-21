package agabridge.service;

import agabridge.protocol.ProtocolConstants;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.net.Socket;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Linux (BlueZ D-Bus ProfileManager1) ve Windows (Winsock2 AF_BTH FFM) uzerinde Bluetooth RFCOMM
 * sunucusu acarak gelen telefon baglantilarini yerel 127.0.0.1:<tcpPort> sunucusuna seffaf olarak kopruler.
 */
public final class BluetoothBridgeService {
    private static final String EMBEDDED_LINUX_HELPER = """
            #!/usr/bin/env python3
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
            CANDIDATE_CHANNELS = (22, 23, 24, 25, 26, 27, 28, 29, 30, 19, 20, 21, 18)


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
                    threading.Thread(
                        target=pipe_sockets,
                        args=(bt_sock, tcp_sock, stop_event, self.active_conns, self.conns_lock, device_path),
                        daemon=True,
                    ).start()
                    threading.Thread(
                        target=pipe_sockets,
                        args=(tcp_sock, bt_sock, stop_event, self.active_conns, self.conns_lock, device_path),
                        daemon=True,
                    ).start()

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
                    for path, ifaces in objects.items():
                        adapter = ifaces.get("org.bluez.Adapter1")
                        if adapter is not None:
                            alias = str(adapter.get("Alias", adapter.get("Name", "Bluetooth")))
                            address = str(adapter.get("Address", ""))
                            powered = bool(adapter.get("Powered", False))
                            if powered and address:
                                return str(path), alias, address, True
                            if fallback is None and address:
                                fallback = (str(path), alias, address, powered)
                    if fallback is not None:
                        return fallback
                except Exception:
                    pass
                return "", "", "", False


            def is_rfcomm_channel_free(adapter_address, channel):
                s = None
                try:
                    s = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
                    s.bind((adapter_address, channel))
                    return True
                except OSError:
                    return False
                finally:
                    if s is not None:
                        try:
                            s.close()
                        except Exception:
                            pass


            def build_sdp_record(service_uuid, channel):
                return (
                    '<?xml version="1.0" encoding="UTF-8" ?>\\n'
                    '<record>\\n'
                    '  <attribute id="0x0001">\\n'
                    '    <sequence>\\n'
                    f'      <uuid value="{service_uuid}"/>\\n'
                    '      <uuid value="0x1101"/>\\n'
                    '    </sequence>\\n'
                    '  </attribute>\\n'
                    '  <attribute id="0x0004">\\n'
                    '    <sequence>\\n'
                    '      <sequence>\\n'
                    '        <uuid value="0x0100"/>\\n'
                    '      </sequence>\\n'
                    '      <sequence>\\n'
                    '        <uuid value="0x0003"/>\\n'
                    f'        <uint8 value="0x{channel:02x}"/>\\n'
                    '      </sequence>\\n'
                    '    </sequence>\\n'
                    '  </attribute>\\n'
                    '  <attribute id="0x0005">\\n'
                    '    <sequence>\\n'
                    '      <uuid value="0x1002"/>\\n'
                    '    </sequence>\\n'
                    '  </attribute>\\n'
                    '  <attribute id="0x0009">\\n'
                    '    <sequence>\\n'
                    '      <sequence>\\n'
                    '        <uuid value="0x1101"/>\\n'
                    '        <uint16 value="0x0102"/>\\n'
                    '      </sequence>\\n'
                    '    </sequence>\\n'
                    '  </attribute>\\n'
                    '  <attribute id="0x0100">\\n'
                    '    <text value="AgaBridge"/>\\n'
                    '  </attribute>\\n'
                    '</record>'
                )


            def register_bluez_profile(bus, service_uuid, adapter_address):
                manager = dbus.Interface(bus.get_object("org.bluez", "/org/bluez"), "org.bluez.ProfileManager1")
                free_channels = [c for c in CANDIDATE_CHANNELS if not adapter_address or is_rfcomm_channel_free(adapter_address, c)]
                if not free_channels:
                    free_channels = list(CANDIDATE_CHANNELS)

                last_err = ""
                for channel in free_channels:
                    opts = {
                        "Role": "server",
                        "Name": "AgaBridge",
                        "Channel": dbus.UInt16(channel),
                        "ServiceRecord": build_sdp_record(service_uuid, channel),
                        "AutoConnect": dbus.Boolean(False),
                        "RequireAuthentication": dbus.Boolean(False),
                        "RequireAuthorization": dbus.Boolean(False),
                    }
                    try:
                        manager.RegisterProfile(PROFILE_PATH, service_uuid, opts)
                        return manager, channel, ""
                    except dbus.DBusException as ex:
                        err_name = ex.get_dbus_name() or ""
                        if "AlreadyExists" in err_name:
                            try:
                                manager.UnregisterProfile(PROFILE_PATH)
                            except Exception:
                                pass
                            try:
                                manager.RegisterProfile(PROFILE_PATH, service_uuid, opts)
                                return manager, channel, ""
                            except Exception as ex2:
                                last_err = f"BlueZ profili baska bir ornekte kayitli ({ex2})"
                        else:
                            last_err = f"BlueZ profili kaydedilemedi (kanal {channel}: {ex})"
                    except Exception as ex:
                        last_err = f"BlueZ profili kaydedilemedi (kanal {channel}: {ex})"

                return None, 0, last_err or "Uygun RFCOMM kanali bulunamadi"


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
                state = {"adapter_path": "", "alias": "", "address": "", "powered": False, "manager": None, "registered": False, "channel": 0}

                def emit_state():
                    if not state["address"]:
                        print("BT_UNAVAILABLE:Bluetooth adaptoru bulunamadi", flush=True)
                        return
                    if not state["registered"]:
                        mgr, chan, err = register_bluez_profile(bus, service_uuid, state["address"])
                        if mgr is None:
                            print(f"BT_UNAVAILABLE:{err}", flush=True)
                            return
                        state["manager"] = mgr
                        state["channel"] = chan
                        state["registered"] = True
                    tag = "ON" if state["powered"] else "OFF"
                    print(f"BT_READY:{state['alias']}|{state['address']}|{tag}|{state['channel']}", flush=True)

                def refresh_adapter():
                    path, alias, address, powered = detect_adapter_info(bus)
                    state["adapter_path"] = path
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
                        state["channel"] = 0
                        refresh_adapter()

                def on_bluez_owner_changed(name, _old_owner, new_owner):
                    if name != "org.bluez":
                        return
                    if not new_owner:
                        state["registered"] = False
                        state["manager"] = None
                        state["channel"] = 0
                        state["address"] = ""
                        state["powered"] = False
                        print("BT_UNAVAILABLE:BlueZ servisi durdu", flush=True)
                    else:
                        state["registered"] = False
                        state["channel"] = 0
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
            """;

    private volatile boolean available = false;
    private volatile String statusText = "Bluetooth hazırlanıyor...";
    private volatile String adapterLabel = "";
    private volatile String adapterAddress = "";

    private volatile Process linuxProcess;
    private PrintWriter linuxWriter;
    private WindowsRfcommServer windowsServer;

    public synchronized void start(int localTcpPort, Consumer<String> statusConsumer) {
        stop();
        if (localTcpPort <= 0) {
            return;
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            startLinuxBluezBridge(localTcpPort, statusConsumer);
        } else if (os.contains("win")) {
            startWindowsRfcommBridge(localTcpPort, statusConsumer);
        } else {
            available = false;
            statusText = "Bu işletim sisteminde Bluetooth köprüsü desteklenmiyor.";
            notifyConsumer(statusConsumer);
        }
    }

    public synchronized void stop() {
        if (linuxWriter != null) {
            try {
                linuxWriter.println("QUIT");
                linuxWriter.flush();
                linuxWriter.close();
            } catch (Exception ignored) {
            }
            linuxWriter = null;
        }
        if (linuxProcess != null) {
            try {
                if (!linuxProcess.waitFor(300, TimeUnit.MILLISECONDS)) {
                    linuxProcess.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                linuxProcess.destroyForcibly();
            }
            linuxProcess = null;
        }
        if (windowsServer != null) {
            windowsServer.stop();
            windowsServer = null;
        }
        available = false;
        adapterAddress = "";
    }

    public boolean isAvailable() {
        return available;
    }

    private static String displayStatus(String value) {
        if (!agabridge.Language.english() || value == null) return value;
        return value
                .replace("Bluetooth hazırlanıyor...", "Preparing Bluetooth...")
                .replace("Bu işletim sisteminde Bluetooth köprüsü desteklenmiyor.", "Bluetooth bridging is unavailable on this operating system.")
                .replace("Bluetooth hazır · ", "Bluetooth ready · ")
                .replace("Bluetooth kapalı · Sistem ayarlarından açın (", "Bluetooth is off · Turn it on in system settings (")
                .replace("Bluetooth köprü hatası: ", "Bluetooth bridge error: ")
                .replace("Bluetooth başlatılamadı (BlueZ / python3-dbus gerekli).", "Cannot start Bluetooth. BlueZ and python3-dbus are required.")
                .replace("Bluetooth başlatılamadı: ", "Cannot start Bluetooth: ")
                .replace("Bluetooth hazır", "Bluetooth ready")
                .replace("Bluetooth köprüsü beklenmedik şekilde kapandı.", "Bluetooth bridge stopped unexpectedly.")
                .replace("Bluetooth hazırlanıyor", "Preparing Bluetooth")
                .replace("Windows Bluetooth (Kanal ", "Windows Bluetooth (channel ")
                .replace("Windows Bluetooth hazır değil: ", "Windows Bluetooth is not ready: ")
                .replace("WSAStartup başarısız: ", "WSAStartup failed: ")
                .replace("Bluetooth RFCOMM soketi açılamadı", "Could not open Bluetooth RFCOMM socket")
                .replace("Bluetooth bind başarısız", "Bluetooth bind failed")
                .replace("Bluetooth kanal numarası alınamadı", "Cannot read Bluetooth channel number")
                .replace("Bluetooth listen başarısız", "Bluetooth listen failed")
                .replace("Windows Bluetooth SDP servis kaydı başarısız", "Windows Bluetooth SDP registration failed")
                .replace("Bluetooth adaptörü bulunamadı", "No Bluetooth adapter found")
                .replace("Bluetooth kapalı (Windows ayarlarından açın)", "Bluetooth is off (Windows settings)")
                .replace("Bluetooth RFCOMM kanalı kullanımda", "Bluetooth RFCOMM channel in use")
                .replace("Bluetooth erişimi engellendi", "Bluetooth access denied")
                .replace("WinSock hata kodu: ", "WinSock error code: ")
                .replace("Bluetooth kapalı", "Bluetooth is off")
                .replace("Bluetooth adaptoru bulunamadi", "No Bluetooth adapter found")
                .replace("BlueZ servisi durdu", "BlueZ service stopped")
                .replace("Eksik parametre", "Missing argument")
                .replace("D-Bus erisilemedi", "Cannot reach D-Bus")
                .replace("Yerel sunucuya baglanilamadi", "Cannot connect to local server")
                .replace("Uygun RFCOMM kanali bulunamadi", "No available RFCOMM channel")
                .replace("Soket kapandi", "Socket closed")
                .replace(" · Kanal ", " · Channel ");
    }

    public String getStatusText() {
        return displayStatus(statusText);
    }

    public String getAdapterLabel() {
        return adapterLabel;
    }

    public String getAdapterAddress() {
        return adapterAddress;
    }

    private void startLinuxBluezBridge(int localTcpPort, Consumer<String> statusConsumer) {
        try {
            Path configDir = Path.of(System.getProperty("user.home"), ".agabridge");
            Path scriptPath = resolveLinuxScript(configDir);

            ProcessBuilder pb = new ProcessBuilder(
                    "python3",
                    scriptPath.toString(),
                    String.valueOf(localTcpPort),
                    ProtocolConstants.BLUETOOTH_SERVICE_UUID
            );
            pb.redirectErrorStream(false);
            Process proc = pb.start();
            this.linuxProcess = proc;

            CountDownLatch initLatch = new CountDownLatch(1);
            AtomicBoolean gotFirstStatus = new AtomicBoolean(false);
            StringBuilder lastStderr = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8)
            );
            BufferedReader errReader = new BufferedReader(
                    new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8)
            );
            PrintWriter writer = new PrintWriter(
                    new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8),
                    true
            );
            this.linuxWriter = writer;

            // stderr akisini surekli tuket ki 64KB pipe tamponu dolup Python surecini kilitlemesin.
            Thread errThread = new Thread(() -> {
                try {
                    String errLine;
                    while ((errLine = errReader.readLine()) != null) {
                        String trimmedErr = errLine.trim();
                        if (!trimmedErr.isEmpty()) {
                            synchronized (lastStderr) {
                                lastStderr.setLength(0);
                                lastStderr.append(trimmedErr);
                            }
                        }
                    }
                } catch (IOException ignored) {
                }
            }, "agabridge-bt-linux-err");
            errThread.setDaemon(true);
            errThread.start();

            Thread t = new Thread(() -> {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (linuxProcess != proc) {
                            break;
                        }
                        String trimmed = line.trim();
                        if (trimmed.startsWith("BT_READY:")) {
                            String[] parts = trimmed.substring(9).split("\\|", 4);
                            String alias = parts.length > 0 ? parts[0] : "Bluetooth";
                            String mac = parts.length > 1 ? parts[1].trim().toUpperCase(Locale.ROOT) : "";
                            boolean powered = parts.length > 2 && "ON".equalsIgnoreCase(parts[2]);
                            String channel = parts.length > 3 ? parts[3].trim() : "";
                            adapterAddress = mac;
                            adapterLabel = mac.isEmpty() ? alias : (alias + " (" + mac + ")");
                            available = powered;
                            String readyText = "Bluetooth hazır · " + adapterLabel;
                            if (!channel.isEmpty() && !"0".equals(channel)) {
                                readyText += " · Kanal " + channel;
                            }
                            statusText = powered
                                    ? readyText
                                    : ("Bluetooth kapalı · Sistem ayarlarından açın (" + alias + ")");
                            gotFirstStatus.set(true);
                            initLatch.countDown();
                            notifyConsumer(statusConsumer);
                        } else if (trimmed.startsWith("BT_UNAVAILABLE:")) {
                            available = false;
                            adapterAddress = "";
                            statusText = trimmed.substring(15).trim();
                            gotFirstStatus.set(true);
                            initLatch.countDown();
                            notifyConsumer(statusConsumer);
                        } else if (trimmed.startsWith("BT_ERROR:")) {
                            statusText = "Bluetooth köprü hatası: " + trimmed.substring(9).trim();
                            notifyConsumer(statusConsumer);
                        }
                    }
                } catch (IOException ignored) {
                } finally {
                    initLatch.countDown();
                    synchronized (BluetoothBridgeService.this) {
                        if (linuxProcess == proc) {
                            linuxProcess = null;
                            linuxWriter = null;
                            available = false;
                            adapterAddress = "";
                            if (!gotFirstStatus.get()) {
                                String errDetail;
                                synchronized (lastStderr) {
                                    errDetail = lastStderr.toString();
                                }
                                statusText = errDetail.isEmpty()
                                        ? "Bluetooth başlatılamadı (BlueZ / python3-dbus gerekli)."
                                        : ("Bluetooth başlatılamadı: " + errDetail);
                            } else if (statusText.startsWith("Bluetooth hazır")) {
                                statusText = "Bluetooth köprüsü beklenmedik şekilde kapandı.";
                            }
                            notifyConsumer(statusConsumer);
                        }
                    }
                }
            }, "agabridge-bt-linux");
            t.setDaemon(true);
            t.start();

            // Ilk durumun gelmesini kisa sure bekle; surec hala canliysa oldurme (adaptor/BlueZ gec gelebilir).
            initLatch.await(3000, TimeUnit.MILLISECONDS);
            if (!proc.isAlive() && !gotFirstStatus.get()) {
                available = false;
                if (statusText.startsWith("Bluetooth hazırlanıyor")) {
                    String errDetail;
                    synchronized (lastStderr) {
                        errDetail = lastStderr.toString();
                    }
                    statusText = errDetail.isEmpty()
                            ? "Bluetooth başlatılamadı (BlueZ / python3-dbus gerekli)."
                            : ("Bluetooth başlatılamadı: " + errDetail);
                }
                notifyConsumer(statusConsumer);
            }
        } catch (Exception ex) {
            available = false;
            statusText = "Bluetooth başlatılamadı: " + ex.getMessage();
            notifyConsumer(statusConsumer);
        }
    }

    private static Path resolveLinuxScript(Path configDir) throws IOException {
        Path projectScript = Path.of("scripts", "bt_bridge.py");
        if (Files.isRegularFile(projectScript)) {
            return projectScript.toAbsolutePath();
        }
        try {
            Path codeSrc = Path.of(BluetoothBridgeService.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path cursor = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
            for (int i = 0; i < 6 && cursor != null; i++) {
                Path candidate = cursor.resolve("scripts").resolve("bt_bridge.py");
                if (Files.isRegularFile(candidate)) {
                    return candidate.toAbsolutePath();
                }
                cursor = cursor.getParent();
            }
        } catch (Exception ignored) {
        }
        Files.createDirectories(configDir);
        Path fallback = configDir.resolve("bt_bridge.py");
        Files.writeString(fallback, EMBEDDED_LINUX_HELPER, StandardCharsets.UTF_8);
        return fallback;
    }

    private void startWindowsRfcommBridge(int localTcpPort, Consumer<String> statusConsumer) {
        try {
            WindowsRfcommServer server = new WindowsRfcommServer(localTcpPort, ProtocolConstants.BLUETOOTH_SERVICE_UUID);
            int channel = server.start();
            this.windowsServer = server;
            this.available = true;
            this.adapterAddress = server.getLocalAddress();
            this.adapterLabel = "Windows Bluetooth (Kanal " + channel + ")";
            this.statusText = "Bluetooth hazır · " + this.adapterLabel
                    + (this.adapterAddress.isEmpty() ? "" : (" [" + this.adapterAddress + "]"));
            notifyConsumer(statusConsumer);
        } catch (Throwable ex) {
            this.available = false;
            this.statusText = "Windows Bluetooth hazır değil: " + ex.getMessage();
            notifyConsumer(statusConsumer);
        }
    }

    private void notifyConsumer(Consumer<String> statusConsumer) {
        if (statusConsumer != null) {
            statusConsumer.accept(getStatusText());
        }
    }

    /**
     * Windows uzerinde Java 25 FFM ile ws2_32.dll (AF_BTH / BTHPROTO_RFCOMM) kullanarak
     * SPP servisi acar, SDP kaydi yapar ve gelen baglantilari yerel TCP portuna kopruler.
     */
    private static final class WindowsRfcommServer {
        private static final int AF_BTH = 32;
        private static final int SOCK_STREAM = 1;
        private static final int BTHPROTO_RFCOMM = 3;
        private static final int NS_BTH = 16;
        private static final int RNRSERVICE_REGISTER = 0;
        private static final int RNRSERVICE_DELETE = 2;
        private static final boolean IS_64_BIT = ValueLayout.ADDRESS.byteSize() == 8;
        private static final long INVALID_SOCKET = IS_64_BIT ? -1L : 0xFFFFFFFFL;

        private final int localTcpPort;
        private final UUID serviceUuid;

        private Arena arena;
        private MethodHandle socketFn;
        private MethodHandle bindFn;
        private MethodHandle getsocknameFn;
        private MethodHandle listenFn;
        private MethodHandle acceptFn;
        private MethodHandle recvFn;
        private MethodHandle sendFn;
        private MethodHandle closesocketFn;
        private MethodHandle wsaSetServiceWFn;
        private MethodHandle wsaGetLastErrorFn;

        private volatile boolean running = false;
        private volatile long serverSocket = INVALID_SOCKET;
        private volatile String localAddress = "";
        private MemorySegment registeredQuerySet;
        private Thread acceptThread;
        private final java.util.Set<Long> activeClientSockets = java.util.concurrent.ConcurrentHashMap.newKeySet();

        WindowsRfcommServer(int localTcpPort, String uuidStr) {
            this.localTcpPort = localTcpPort;
            this.serviceUuid = UUID.fromString(uuidStr);
        }

        String getLocalAddress() {
            return localAddress;
        }

        int start() throws Throwable {
            arena = Arena.ofShared();
            Linker linker = Linker.nativeLinker();
            SymbolLookup ws2 = SymbolLookup.libraryLookup("ws2_32.dll", Arena.global());
            ValueLayout sockLayout = IS_64_BIT ? ValueLayout.JAVA_LONG : ValueLayout.JAVA_INT;

            MethodHandle wsaStartupFn = linker.downcallHandle(
                    ws2.find("WSAStartup").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_SHORT, ValueLayout.ADDRESS)
            );
            socketFn = linker.downcallHandle(
                    ws2.find("socket").orElseThrow(),
                    FunctionDescriptor.of(sockLayout, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
            );
            bindFn = linker.downcallHandle(
                    ws2.find("bind").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
            );
            getsocknameFn = linker.downcallHandle(
                    ws2.find("getsockname").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );
            listenFn = linker.downcallHandle(
                    ws2.find("listen").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout, ValueLayout.JAVA_INT)
            );
            acceptFn = linker.downcallHandle(
                    ws2.find("accept").orElseThrow(),
                    FunctionDescriptor.of(sockLayout, sockLayout, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );
            recvFn = linker.downcallHandle(
                    ws2.find("recv").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
            );
            sendFn = linker.downcallHandle(
                    ws2.find("send").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
            );
            closesocketFn = linker.downcallHandle(
                    ws2.find("closesocket").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, sockLayout)
            );
            wsaSetServiceWFn = linker.downcallHandle(
                    ws2.find("WSASetServiceW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
            );
            wsaGetLastErrorFn = linker.downcallHandle(
                    ws2.find("WSAGetLastError").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT)
            );

            MemorySegment wsaData = arena.allocate(512);
            int wsaRc = (int) wsaStartupFn.invokeExact((short) 0x0202, wsaData);
            if (wsaRc != 0) {
                stop();
                throw new IOException("WSAStartup başarısız: " + wsaRc);
            }

            long sock = invokeSocket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM);
            if (sock == INVALID_SOCKET) {
                int wsaErr = lastWsaError();
                stop();
                throw new IOException(describeWsaError("Bluetooth RFCOMM soketi açılamadı", wsaErr));
            }
            serverSocket = sock;

            // SOCKADDR_BTH (packed, 30 byte):
            // 0..1: USHORT addressFamily = 32
            // 2..9: ULONGLONG btAddr = 0
            // 10..25: GUID serviceClassId (0)
            // 26..29: ULONG port = -1 (BT_PORT_ANY)
            MemorySegment addr = arena.allocate(30);
            addr.fill((byte) 0);
            addr.set(ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 0, (short) AF_BTH);
            addr.set(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 26, -1);

            int bindRc = invokeBind(sock, addr, 30);
            if (bindRc != 0) {
                int wsaErr = lastWsaError();
                stop();
                throw new IOException(describeWsaError("Bluetooth bind başarısız", wsaErr));
            }

            MemorySegment addrLen = arena.allocate(ValueLayout.JAVA_INT);
            addrLen.set(ValueLayout.JAVA_INT, 0, 30);
            int nameRc = invokeGetsockname(sock, addr, addrLen);
            if (nameRc != 0) {
                int wsaErr = lastWsaError();
                stop();
                throw new IOException(describeWsaError("Bluetooth kanal numarası alınamadı", wsaErr));
            }
            int assignedChannel = addr.get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 26);
            long btAddrVal = addr.get(ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 2);
            this.localAddress = formatBluetoothAddress(btAddrVal);

            int listenRc = invokeListen(sock, 4);
            if (listenRc != 0) {
                int wsaErr = lastWsaError();
                stop();
                throw new IOException(describeWsaError("Bluetooth listen başarısız", wsaErr));
            }

            registerSdpService(addr);

            running = true;
            acceptThread = new Thread(this::acceptLoop, "agabridge-bt-win-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return assignedChannel;
        }

        private void registerSdpService(MemorySegment localAddr) throws Throwable {
            MemorySegment guidSeg = arena.allocate(16);
            writeWindowsGuid(guidSeg, serviceUuid);

            MemorySegment serviceName = allocateWideString(arena, "AgaBridge");
            MemorySegment comment = allocateWideString(arena, "AgaBridge Sync Service");

            MemorySegment csAddr;
            MemorySegment qs;
            if (IS_64_BIT) {
                // CSADDR_INFO (64-bit Windows: 40 bytes)
                csAddr = arena.allocate(40, 8);
                csAddr.fill((byte) 0);
                csAddr.set(ValueLayout.ADDRESS, 0, localAddr);
                csAddr.set(ValueLayout.JAVA_INT, 8, 30);
                csAddr.set(ValueLayout.ADDRESS, 16, localAddr);
                csAddr.set(ValueLayout.JAVA_INT, 24, 30);
                csAddr.set(ValueLayout.JAVA_INT, 32, SOCK_STREAM);
                csAddr.set(ValueLayout.JAVA_INT, 36, BTHPROTO_RFCOMM);

                // WSAQUERYSETW (64-bit Windows: 120 bytes)
                qs = arena.allocate(120, 8);
                qs.fill((byte) 0);
                qs.set(ValueLayout.JAVA_INT, 0, 120);
                qs.set(ValueLayout.ADDRESS, 8, serviceName);
                qs.set(ValueLayout.ADDRESS, 16, guidSeg);
                qs.set(ValueLayout.ADDRESS, 32, comment);
                qs.set(ValueLayout.JAVA_INT, 40, NS_BTH);
                qs.set(ValueLayout.JAVA_INT, 88, 1);
                qs.set(ValueLayout.ADDRESS, 96, csAddr);
            } else {
                // CSADDR_INFO (32-bit Windows: 24 bytes)
                csAddr = arena.allocate(24, 4);
                csAddr.fill((byte) 0);
                csAddr.set(ValueLayout.ADDRESS, 0, localAddr);
                csAddr.set(ValueLayout.JAVA_INT, 4, 30);
                csAddr.set(ValueLayout.ADDRESS, 8, localAddr);
                csAddr.set(ValueLayout.JAVA_INT, 12, 30);
                csAddr.set(ValueLayout.JAVA_INT, 16, SOCK_STREAM);
                csAddr.set(ValueLayout.JAVA_INT, 20, BTHPROTO_RFCOMM);

                // WSAQUERYSETW (32-bit Windows: 60 bytes)
                qs = arena.allocate(60, 4);
                qs.fill((byte) 0);
                qs.set(ValueLayout.JAVA_INT, 0, 60);
                qs.set(ValueLayout.ADDRESS, 4, serviceName);
                qs.set(ValueLayout.ADDRESS, 8, guidSeg);
                qs.set(ValueLayout.ADDRESS, 16, comment);
                qs.set(ValueLayout.JAVA_INT, 20, NS_BTH);
                qs.set(ValueLayout.JAVA_INT, 44, 1);
                qs.set(ValueLayout.ADDRESS, 48, csAddr);
            }

            int rc = (int) wsaSetServiceWFn.invokeExact(qs, RNRSERVICE_REGISTER, 0);
            if (rc != 0) {
                int wsaErr = lastWsaError();
                stop();
                throw new IOException(describeWsaError("Windows Bluetooth SDP servis kaydı başarısız", wsaErr));
            }
            registeredQuerySet = qs;
        }

        private void acceptLoop() {
            while (running && serverSocket != INVALID_SOCKET) {
                try {
                    long clientSock = invokeAccept(serverSocket);
                    if (clientSock == INVALID_SOCKET) {
                        if (!running) {
                            break;
                        }
                        continue;
                    }
                    Thread bridgeThread = new Thread(() -> bridgeClient(clientSock), "agabridge-bt-win-client");
                    bridgeThread.setDaemon(true);
                    bridgeThread.start();
                } catch (Throwable ex) {
                    if (!running) {
                        break;
                    }
                }
            }
        }

        private void bridgeClient(long btClientSock) {
            activeClientSockets.add(btClientSock);
            AtomicBoolean btClosed = new AtomicBoolean(false);
            Runnable closeBtOnce = () -> {
                if (btClosed.compareAndSet(false, true)) {
                    activeClientSockets.remove(btClientSock);
                    closeNativeSocketQuietly(btClientSock);
                }
            };
            try (Socket tcp = new Socket("127.0.0.1", localTcpPort)) {
                tcp.setTcpNoDelay(true);
                InputStream tcpIn = tcp.getInputStream();
                OutputStream tcpOut = tcp.getOutputStream();

                Thread tcpToBt = new Thread(() -> {
                    try (Arena ioArena = Arena.ofConfined()) {
                        byte[] buf = new byte[8192];
                        MemorySegment nativeBuf = ioArena.allocate(buf.length);
                        int read;
                        while (running && (read = tcpIn.read(buf)) != -1) {
                            int off = 0;
                            while (off < read) {
                                int chunk = read - off;
                                MemorySegment.copy(buf, off, nativeBuf, ValueLayout.JAVA_BYTE, 0, chunk);
                                int sent = invokeSend(btClientSock, nativeBuf, chunk, 0);
                                if (sent <= 0) {
                                    return;
                                }
                                off += sent;
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        closeBtOnce.run();
                    }
                }, "agabridge-bt-win-tx");
                tcpToBt.setDaemon(true);
                tcpToBt.start();

                try (Arena ioArena = Arena.ofConfined()) {
                    MemorySegment nativeBuf = ioArena.allocate(8192);
                    byte[] javaBuf = new byte[8192];
                    while (running) {
                        int n = invokeRecv(btClientSock, nativeBuf, javaBuf.length, 0);
                        if (n <= 0) {
                            break;
                        }
                        MemorySegment.copy(nativeBuf, ValueLayout.JAVA_BYTE, 0, javaBuf, 0, n);
                        tcpOut.write(javaBuf, 0, n);
                        tcpOut.flush();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                closeBtOnce.run();
            }
        }

        void stop() {
            running = false;
            for (Long cSock : new java.util.ArrayList<>(activeClientSockets)) {
                if (activeClientSockets.remove(cSock)) {
                    closeNativeSocketQuietly(cSock);
                }
            }
            if (registeredQuerySet != null && wsaSetServiceWFn != null) {
                try {
                    int ignored = (int) wsaSetServiceWFn.invokeExact(registeredQuerySet, RNRSERVICE_DELETE, 0);
                } catch (Throwable ignored) {
                }
                registeredQuerySet = null;
            }
            long sock = serverSocket;
            serverSocket = INVALID_SOCKET;
            if (sock != INVALID_SOCKET) {
                closeNativeSocketQuietly(sock);
            }
            Thread t = acceptThread;
            acceptThread = null;
            if (t != null && t != Thread.currentThread()) {
                try {
                    t.join(450L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            if (arena != null) {
                try {
                    arena.close();
                } catch (Exception ignored) {
                }
                arena = null;
            }
        }

        private int lastWsaError() {
            if (wsaGetLastErrorFn == null) {
                return 0;
            }
            try {
                return (int) wsaGetLastErrorFn.invokeExact();
            } catch (Throwable ignored) {
                return 0;
            }
        }

        private static String describeWsaError(String prefix, int wsaErr) {
            String detail = switch (wsaErr) {
                case 10047 -> "Bluetooth adaptörü bulunamadı";
                case 10050, 10051 -> "Bluetooth kapalı (Windows ayarlarından açın)";
                case 10048 -> "Bluetooth RFCOMM kanalı kullanımda";
                case 10013 -> "Bluetooth erişimi engellendi";
                default -> "WinSock hata kodu: " + wsaErr;
            };
            return prefix + " (" + detail + ").";
        }

        private long invokeSocket(int af, int type, int proto) throws Throwable {
            if (IS_64_BIT) {
                return (long) socketFn.invokeExact(af, type, proto);
            }
            return Integer.toUnsignedLong((int) socketFn.invokeExact(af, type, proto));
        }

        private int invokeBind(long sock, MemorySegment addr, int len) throws Throwable {
            if (IS_64_BIT) {
                return (int) bindFn.invokeExact(sock, addr, len);
            }
            return (int) bindFn.invokeExact((int) sock, addr, len);
        }

        private int invokeGetsockname(long sock, MemorySegment addr, MemorySegment addrLen) throws Throwable {
            if (IS_64_BIT) {
                return (int) getsocknameFn.invokeExact(sock, addr, addrLen);
            }
            return (int) getsocknameFn.invokeExact((int) sock, addr, addrLen);
        }

        private int invokeListen(long sock, int backlog) throws Throwable {
            if (IS_64_BIT) {
                return (int) listenFn.invokeExact(sock, backlog);
            }
            return (int) listenFn.invokeExact((int) sock, backlog);
        }

        private long invokeAccept(long sock) throws Throwable {
            if (IS_64_BIT) {
                return (long) acceptFn.invokeExact(sock, MemorySegment.NULL, MemorySegment.NULL);
            }
            return Integer.toUnsignedLong((int) acceptFn.invokeExact((int) sock, MemorySegment.NULL, MemorySegment.NULL));
        }

        private int invokeRecv(long sock, MemorySegment buf, int len, int flags) throws Throwable {
            if (IS_64_BIT) {
                return (int) recvFn.invokeExact(sock, buf, len, flags);
            }
            return (int) recvFn.invokeExact((int) sock, buf, len, flags);
        }

        private int invokeSend(long sock, MemorySegment buf, int len, int flags) throws Throwable {
            if (IS_64_BIT) {
                return (int) sendFn.invokeExact(sock, buf, len, flags);
            }
            return (int) sendFn.invokeExact((int) sock, buf, len, flags);
        }

        private void closeNativeSocketQuietly(long sock) {
            if (closesocketFn != null && sock != INVALID_SOCKET) {
                try {
                    if (IS_64_BIT) {
                        int ignored = (int) closesocketFn.invokeExact(sock);
                    } else {
                        int ignored = (int) closesocketFn.invokeExact((int) sock);
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        private static void writeWindowsGuid(MemorySegment seg, UUID uuid) {
            long msb = uuid.getMostSignificantBits();
            long lsb = uuid.getLeastSignificantBits();
            int data1 = (int) (msb >>> 32);
            short data2 = (short) ((msb >>> 16) & 0xFFFF);
            short data3 = (short) (msb & 0xFFFF);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 0, data1);
            seg.set(ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 4, data2);
            seg.set(ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), 6, data3);
            for (int i = 0; i < 8; i++) {
                seg.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) ((lsb >>> (56 - i * 8)) & 0xFF));
            }
        }

        private static MemorySegment allocateWideString(Arena arena, String s) {
            MemorySegment seg = arena.allocate((long) (s.length() + 1) * 2L, 2);
            for (int i = 0; i < s.length(); i++) {
                seg.set(ValueLayout.JAVA_CHAR_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), i * 2L, s.charAt(i));
            }
            seg.set(ValueLayout.JAVA_CHAR_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), s.length() * 2L, '\0');
            return seg;
        }

        private static String formatBluetoothAddress(long btAddr) {
            if (btAddr == 0L) {
                return "";
            }
            return String.format(
                    Locale.ROOT,
                    "%02X:%02X:%02X:%02X:%02X:%02X",
                    (int) ((btAddr >>> 40) & 0xFFL),
                    (int) ((btAddr >>> 32) & 0xFFL),
                    (int) ((btAddr >>> 24) & 0xFFL),
                    (int) ((btAddr >>> 16) & 0xFFL),
                    (int) ((btAddr >>> 8) & 0xFFL),
                    (int) (btAddr & 0xFFL)
            );
        }
    }
}
