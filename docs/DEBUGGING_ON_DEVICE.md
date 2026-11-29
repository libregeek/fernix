# Debugging on a Physical Device — Capturing Logs

How to capture and read logs from Fernix on a real phone, for example while it plays through a
Bluetooth speaker. It was written for a Xiaomi/Redmi phone (MIUI / HyperOS) and a Fedora host,
but the `adb` steps are the same on any Android phone.

`adb` comes from Fedora's `android-tools` package (see
[DEVELOPMENT_SETUP_FEDORA.md](DEVELOPMENT_SETUP_FEDORA.md), section 1).

---

## 1. Turn on Developer options on the phone

1. **Settings → About phone** → tap **OS version** (shown as "MIUI version" or "HyperOS version")
   **7 times** until it says *"You are now a developer"*.
2. **Settings → Additional settings → Developer options**, then turn on:
   - **USB debugging**.
   - **Logger buffer size** → **16M**, so long sessions don't lose older lines.
   - *(Optional)* **Enable Bluetooth HCI snoop log**: only when the Bluetooth packets themselves
     need inspecting. It is rarely needed.

You don't need *"USB debugging (Security settings)"*. It needs a Mi account and a SIM card, and it
only controls tapping and typing on the phone from the computer.

On other phones Developer options is usually under **Settings → System**, and the build number is
in **About phone**.

## 2. Connect the phone

### Over USB

1. Connect a USB cable that carries data. On the phone, set the USB mode to **File transfer**.
2. Run `adb devices`. Accept **"Allow USB debugging?"** on the phone and tick **Always allow**.
3. Run `adb devices` again. It should list the phone's serial followed by `device`.

| `adb devices` shows | Fix |
|---|---|
| `unauthorized` | Accept the prompt on the phone. If no prompt appears, use **Revoke USB debugging authorizations** in Developer options, then reconnect. |
| `no permissions` | The udev rules aren't active yet. Unplug and replug the phone. If that doesn't help, reinstall `android-tools` (`sudo dnf reinstall android-tools`) and replug. |
| nothing | Try a different cable or port, and check the USB mode is **File transfer**. |

### Over Wi-Fi (no cable)

The phone and the computer must be on the same Wi-Fi network. Wireless debugging needs Android 11
or later. On Android 10, connect over USB once and then switch with `adb tcpip 5555` and
`adb connect <phone-ip>:5555`.

1. Developer options → **Wireless debugging** → turn it on and tap it.
2. Tap **Pair device with pairing code**, then on the computer run:
   ```bash
   adb pair <ip>:<pairing-port>        # enter the 6-digit code
   adb connect <ip>:<port>             # the port on the Wireless debugging screen, not the pairing port
   ```

## 3. Check the phone and the installed build

```bash
adb shell getprop ro.product.model                     # phone model
adb shell getprop ro.build.version.release             # Android version
adb shell dumpsys package io.github.libregeek.fernix | grep -E 'versionName|lastUpdateTime'
```

Check that the background restrictions won't stop playback:

```bash
adb shell cmd appops get io.github.libregeek.fernix RUN_ANY_IN_BACKGROUND   # should be "allow"
adb shell dumpsys deviceidle whitelist | grep -i fernix                     # present = exempt from battery optimisation
adb shell am get-standby-bucket io.github.libregeek.fernix                  # 10 active … 40 rare; doesn't affect playback
```

MIUI also has its own battery saver, separate from Android's. If playback stops with the screen
off, set **Settings → Apps → Fernix → Battery saver → No restrictions** and test again. That
shows whether the system stopped Fernix or Fernix has a bug.

## 4. Capture a log while reproducing the problem

1. Set up the situation first (for example, pair and connect the Bluetooth speaker). Then run:

   ```bash
   mkdir -p ~/fernix-logs && cd ~/fernix-logs
   adb logcat -c                                        # clear the old log
   adb logcat -v threadtime > fernix-$(date +%y%m%d-%H%M).log   # leave running
   ```

2. On the phone, reproduce the problem: play, skip, pause, use the speaker's buttons, lock the
   screen, and so on.
3. **Write down roughly when each problem happens** (by the phone's clock). That makes it much
   easier to find in the log.
4. Press **Ctrl+C** to stop the capture.

Before disconnecting the speaker, save the current audio, media session and Bluetooth state:

```bash
adb shell dumpsys media_session      > mediasession.txt
adb shell dumpsys audio              > audio.txt
adb shell dumpsys bluetooth_manager  > bluetooth.txt
```

The full system log is captured on purpose. Bluetooth and audio problems usually show up in system
processes (`bt_stack`, `A2dpStateMachine`, `AudioFlinger`), not only in Fernix. To watch only
Fernix's lines live:

```bash
adb logcat -v threadtime --pid=$(adb shell pidof -s io.github.libregeek.fernix)
```

> **Privacy:** logs and dumps contain Bluetooth device addresses, song titles and other apps'
> activity. Keep them outside the repository (hence `~/fernix-logs`) and don't commit them.

## 5. Reading the log

Set these first:

```bash
LOG=fernix-YYMMDD-HHMM.log
```

Fernix's process ID (the third column in `threadtime` format). The process may have restarted
during the capture, so check every line:

```bash
grep -E 'Start proc [0-9]+:io.github.libregeek.fernix|pid:[0-9]+,activity:io.github.libregeek.fernix' $LOG
PID=<pid>
```

### Crashes, ANRs, the process being stopped

```bash
grep -E 'FATAL EXCEPTION|ANR in|AndroidRuntime' $LOG
grep -iE 'fernix' $LOG | grep -iE 'died|kill|lowmemorykiller|force stop|Process .* has died'
```

### Warnings and errors from Fernix, one line per kind

```bash
awk -v p=$PID '$3==p && ($5=="E"||$5=="W"||$5=="F")' $LOG | cut -c1-220 \
  | awk '{k=$0; sub(/^[^ ]+ [^ ]+ +[0-9]+ +[0-9]+ /,"",k); gsub(/[0-9]+/,"#",k); if(!(k in s)){s[k]=1; print}}'
```

### Bluetooth connection, codec and streaming

```bash
grep -E 'Connection state ..:|A2DP Playing state|bta_av_str_stopped|bta_av_start_ok|codecName:' $LOG | cut -c1-200
```

- `Connection state …: CONNECTED->DISCONNECTED` while playing means the speaker dropped the link.
- `A2DP Playing state PLAYING->NOT_PLAYING` together with `bta_av_str_stopped` is normal on
  pause, skip and seek: the stream is suspended when the audio output is released.
- `codecName:` shows the codec chosen (SBC, AAC, LDAC…) and its sample rate.

### Playback timeline (as Bluetooth's remote-control service sees it)

```bash
grep -E 'onPlaybackStateChanged\(\): io.github.libregeek.fernix' $LOG \
  | grep -oE '^[^ ]+ [^ ]+|state=[0-9]+, position=[0-9]+' | paste - -
```

`state`: 2 paused, 3 playing, 6 buffering (shown briefly on every skip). When `position` drops
back to near zero, a new track has started.

### Fernix's audio output

```bash
awk -v p=$PID '$3==p' $LOG | grep -E 'AudioTrack: (set|start|pause|stop|~)|Created component|MediaCodecAudioRenderer'
```

A new `AudioTrack` on every skip or seek is normal. A `sampleRate` change shows the track's format.

### Audio focus (another app or a call interrupting)

```bash
grep -nE 'Focus stack|requestAudioFocus|abandonAudioFocus' audio.txt | tail -20
```

## 6. Known harmless messages

These appeared during a clean Bluetooth test on a Redmi 9i (Android 10, MediaTek) and are **not**
bugs:

| Message | Meaning |
|---|---|
| `MediaCodecAudioRenderer: Audio sink error … Unexpected audio track timestamp discontinuity` | Media3 noticed uneven audio timing from the phone, usually when one song runs into the next. It corrects itself and keeps playing. |
| `AudioTrack: isLongTimeZoreData zoer date time N Seconds` (sic) | MediaTek's audio system reporting silent audio, for example a quiet song ending. |
| `Device is not registered for … updates` (`bt_stack`) | The speaker uses an older version of the Bluetooth remote-control protocol and doesn't ask for song titles or play status. |
| `Slow Binder … IContentProvider, code=23` | Opening a file through MediaStore was slow (it took ~0.5 s on that phone). This is why a skip to a song that isn't preloaded can take about half a second. |
| `DRM/DcfDecoder`, `MtkACodec: Not expected one`, `ion: ioctl … failed` | Messages from the phone's own MediaTek software. |
| `controllers: N` (large) in `mediasession.txt` | Other apps (system UI, Bluetooth, MIUI and Google services) listening to the session. Fernix itself creates one controller. |

## 7. When done

Turn off **USB debugging** / **Wireless debugging** and, if it was enabled, the
**Bluetooth HCI snoop log**.
