# AgaBridge

Connect your Android phone to Windows or Linux over a **local network or Bluetooth**. Either connection lets you send files and copy text between devices. After installation, you can use AgaBridge without an account, internet access or KDE Connect.

![Desktop home screen with the orange pairing tile at the top left, a folder and clipboard at the top right, and screen and input controls below](docs/screenshots/desktop.png)

**The orange tile** opens pairing. Once connected, it shows your phone’s name, connection type and battery level when available. The desktop screenshots use Turkish labels. Look for the same icons on Android.

## Downloads

Choose one desktop download and install the main Android app on your phone.

| Platform | Official download |
| --- | --- |
| Windows x64 | [AgaBridge 0.1.3 installer (.exe)](https://github.com/AgaBridge/desktop/releases/download/v0.1.3/AgaBridge-Setup-0.1.3-x64.exe) |
| Linux x86-64 | [AgaBridge 0.1.2 AppImage](https://github.com/AgaBridge/desktop/releases/download/v0.1.2/AgaBridge-0.1.2-x86_64.AppImage) |
| Android | [AgaBridge 1.2.2 APK](https://github.com/AgaBridge/android/releases/download/v1.2.2/AgaBridge-1.2.2.apk) |
| Android add-on | [AgaBridge Plugin 1.2.1 APK](https://github.com/AgaBridge/android/releases/download/v1.2.2/AgaBridge-Plugin-1.2.1.apk) (optional) |

The **main Android app** handles pairing, files, clipboard sharing, remote input and screen viewing. Install the **optional plugin** on your phone to forward phone notifications and call alerts, control phone media from your computer, or tap and scroll on the mirrored screen. Open the plugin to enable the permissions for each feature you want.

## Install and pair

<img align="right" src="docs/screenshots/android.png" width="204" alt="Android home screen with Scan QR code and Bluetooth and code in the orange pairing card" />

Run the Windows installer or mark the Linux AppImage as executable and open it. Install the main APK on Android. Open both apps and select the orange phone tile on your computer.

### Local network · Scan a QR code

Connect both devices to the same local network. Select **Wi-Fi** on the computer. On Android, tap **Scan QR code**, allow camera access and scan the code on the computer.

### Bluetooth · Use a six-digit code

1. Turn on Bluetooth on both devices. Select **Bluetooth** in the desktop app.
2. On Android, tap **Bluetooth and code** → **Connect via Bluetooth**. Allow Bluetooth access when prompted.
3. Select your computer, complete any system pairing prompts and enter the six-digit code from AgaBridge’s **Bluetooth** tab.

<br clear="right" />

Both devices need Bluetooth Classic (RFCOMM) support for this option. On Linux, the Bluetooth helper uses BlueZ and Python 3 with D-Bus and GLib bindings (`dbus` and `gi`).

## Send your first file

Open the yellow folder on both devices. Here, the computer is sending `Sound-check.wav` while Android shows its progress under **Received files**. The earlier transfer, `Photo-walk.txt`, is already available to download.

<table>
<tr><th>Desktop</th><th>Android</th></tr>
<tr>
<td width="78%"><img src="docs/screenshots/files-desktop.png" alt="Desktop sending Sound-check.wav with the progress bar at 65 percent and Photo-walk.txt in the transfer history" /></td>
<td width="22%"><img src="docs/screenshots/files-android.png" alt="Android receiving Sound-check.wav above the Download button for Photo-walk.txt" /></td>
</tr>
</table>

- **Computer to phone.** Drop a file onto the folder and click the send button below it. On Android, find the file under **Received files** and tap **Download** to save it to Downloads.
- **Phone to computer.** Tap **Choose and send file** on Android and pick a photo or document. Click the folder shortcut at the top right of the desktop history to open your computer’s `Downloads/AgaBridge` folder.

## Find a note you copied earlier

Open the purple clipboard tile on your computer. The editor on the left sends new text to your phone. The history on the right lets you reuse an older note without sending it again.

![Desktop clipboard with a blank editor on the left and three sample notes on the right, including a reminder to bring a tripod](docs/screenshots/clipboard.png)

**To find a note**, enter a word in the search box above the history. In this example, searching for `tripod` leaves just the first reminder. The green badge on the matching note tells you it came from the phone. Double-click it to copy the text, then paste it into any desktop app.

**To send a new note**, type in the left panel and press **Ctrl+Enter**. Open **Clipboard** on Android to find the new text.

## Use your phone as a touchpad

Open the green mouse tile on your computer and turn on the switch below the orange panel. Then open **Remote mouse** on Android. Look for **Remote mouse active** above the dotted area. The orange ring follows your finger as you move the pointer.

<table>
<tr><th>Desktop</th><th>Android</th></tr>
<tr>
<td width="76%"><img src="docs/screenshots/mouse-desktop.png" alt="Remote mouse enabled with a movement event recorded beneath the pointer preview" /></td>
<td width="24%"><img src="docs/screenshots/mouse-android.png" alt="Active Android touchpad with an orange ring marking a drag gesture" /></td>
</tr>
</table>

- **Move and click.** Slide one finger across the dotted area. Tap to left-click, press and hold to right-click, or use the two buttons at the bottom.
- **Scroll and type.** Drag two fingers to scroll. Tap the keyboard icon beside **Speed** to type on the computer.

If the pointer moves too far, lower the top desktop slider. The second slider adjusts scrolling independently.

## Play with a phone controller

Open the controller tile on your computer. Choose an input mode and turn on the switch above it. Open **Gamepad** on Android and hold the phone sideways.

- **Keyboard and mouse mode** needs no extra gamepad driver. In the example below, the left stick maps to WASD and **A** maps to Space.
- **Virtual controller mode** may require a driver on Windows (vJoy or ViGEmBus, depending on the mode). On Linux, AgaBridge needs write access to `/dev/uinput` to create a virtual controller.

<table>
<tr><th>Desktop</th><th>Android</th></tr>
<tr>
<td width="48%"><img src="docs/screenshots/gamepad-desktop.png" alt="Desktop controller preview with A lit green in keyboard and mouse mode" /></td>
<td width="52%"><img src="docs/screenshots/gamepad-android.png" alt="Landscape Android controller with the A button held down" /></td>
</tr>
</table>

**Check the controls before opening a game.** Hold **A** on your phone. The matching button should light up green in the desktop preview, as it does in both screenshots. Release it and move the left stick to check the direction.

If a stick moves when you lift your thumb, increase the dead zone with the slider above the preview. The switch below it shows network latency in milliseconds.

## Mirror your Android screen

Use **Wi-Fi** mode on the same local network and make sure **FFmpeg** is available on your computer. Bluetooth cannot carry the video stream. Open the blue monitor tile on both devices.

<table>
<tr><th>Desktop</th><th>Android</th></tr>
<tr>
<td width="74%"><img src="docs/screenshots/mirror-desktop.png" alt="Desktop showing a live view of the Android screen with the sharing timer at four seconds" /></td>
<td width="26%"><img src="docs/screenshots/mirror-android.png" alt="Android sharing its screen with the Stop mirroring button visible and the plugin absent" /></td>
</tr>
</table>

1. On Android, tap **Start mirroring** and approve the screen sharing prompt. The phone’s display appears on the right. Here, both screens show the same red timer at four seconds and the **Stop mirroring** button.
2. If playback stutters, stop the stream, select **720p at 30 fps** on the left and restart mirroring from the computer. Approve the new request on your phone.
3. Tap **Stop mirroring** on Android when you finish.

**What does “Plugin missing” mean?** You can still view the screen. To tap or scroll on the phone from your computer, install the optional Android plugin and enable touch control in its settings.
