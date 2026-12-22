Relay Linux 0.3.1 EXPERIMENTAL - KNULLI AArch64
================================================
Extract into SHARE/roms/ports/ with the launcher beside relay-linux/.
Refresh EmulationStation and launch Relay Linux.

QR login: Telegram -> Settings -> Devices -> Link Desktop Device.
Only use your own account. The test uses the standard Telegram TDLib API.
The credentials identify the app, not an account; an account session
requires your explicit confirmation. They are embedded in the binary
like the Android build and can be extracted from it.

Controls:
  D-pad: navigate; A: open/play; B: back; X: refresh; Y: settings.
  At the root, B opens exit confirmation; START confirms.
  Default A/B mapping: Nintendo. Settings can restore SDL mapping.
  If input is reversed on another device, edit settings.ini in the
  session directory to set buttons=sdl, or select the setting with START.
  X/Y remain as reported by SDL. Keyboard Return/Esc remain unchanged.
  Playing: A pause, left/right seek 10 s, B return, X show DBG.
  2FA: on-screen keyboard, X case, Y erase, START submit, B exit.
  The experimental virtual keyboard supports common ASCII characters;
  complex 2FA passwords are not supported in this first build.

The first version shows up to 100 main-list chats/topics and first video
and document search pages. Individual MP4/MKV/etc only; no binary
multi-part files or external history synchronization.

MPV plays from an ephemeral, randomly addressed service bound ONLY to
127.0.0.1. TDLib requests 16 MiB windows. Relay reads confirmed downloaded
ranges directly, with TDLib readFilePart fallback. Files are stored temporarily in
Relay's dedicated data directory; this version does NOT reclaim each
played range during playback. It requests removal of the local copy
after finishing. Do not select very large files if storage is limited.

Session/database: /userdata/system/configs/relay-linux/
A random database key is stored beside the encrypted TDLib database.
This is NOT equivalent to Android Keystore: anyone with access to the
SD card, especially exFAT or network shares, might access both. Keep your
card private. For a test use a secondary account if desired. Relay never
intentionally logs the QR link, password, or API credentials.
Never share the db/, files/ or session.key directories/files.
If you want to revoke a session, use Telegram's Devices screen.

Settings:
  Renderer: SDL (default), or GPU experiment with SDL fallback.
  Playback profile: Normal (default), or Light (MPV fast + stereo).
  GPU rendering is not hardware video decoding; if it fails, restore SDL.
  Export diagnostics: copies the four logs below to
  SHARE/roms/ports/relay-linux/diagnostics/ (no session files).
  Export and retain each test before playing another video.

Diagnostics to share after reviewing:
  /userdata/system/configs/relay-linux/relay-launch.txt
  /userdata/system/configs/relay-linux/playback.log
  /userdata/system/configs/relay-linux/playback-dbg.txt
  /userdata/system/configs/relay-linux/stream-trace.txt
These may include local paths or media metadata. Never share other files.
DBG CPU usage is per process (100% = one core). RSS is not PSS.
The MPV built into KNULLI is used; no hardware decoder is bundled.
The new direct-read and GPU paths require validation on real devices.
