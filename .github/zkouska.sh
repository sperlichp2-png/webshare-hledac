P=cz.sperlich.webshare
shot() { adb exec-out screencap -p > /tmp/s.png; ffmpeg -loglevel error -y -i /tmp/s.png -vf scale=960:-1 -q:v 5 zkouska/$1.jpg; }
adb root; sleep 3; adb wait-for-device
mer() { # soubor, nazev, rezim prekladu
  adb uninstall $P >/dev/null 2>&1; adb install -r zkouska/$1 >/dev/null
  adb shell cmd package compile -m $3 -f $P
  for i in 1 2 3 4 5 6 7 8; do adb shell am force-stop $P; sleep 1; adb shell am start -W -n $P/.MainActivity | grep TotalTime | tr -dc 0-9; echo -n ' '; done | sed "s/^/MERENI $2 $3: /"; echo
}
mer stara.apk stara verify; mer nova.apk nova verify
mer stara.apk stara speed-profile; mer nova.apk nova speed-profile
sleep 2; shot start
# Prehravac: AC3 zvuk (FFmpeg) a obraz h264
ffmpeg -loglevel error -y -f lavfi -i testsrc=size=640x360:rate=25 -f lavfi -i sine=440 -t 120 -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a ac3 zkouska/v.mkv
(cd zkouska && python3 -m http.server 8099 >/tmp/http.log 2>&1 &)
adb logcat -c
adb shell am start -n $P/.PlayerActivity --es url http://10.0.2.2:8099/v.mkv --es title "Zkouska_S01E02" --es name "Zkouska.S01E02.CZ.mkv" --es ident zk1 --es type mkv
sleep 25; shot prehravac
adb logcat -d | grep -iE "FfmpegAudio|ffmpeg|AndroidRuntime|FATAL|ExoPlayerImplInternal|Player error" | head -20 | sed 's/^/LOG /'
adb shell dumpsys media_session | grep -E "state=PlaybackState" | head -3 | sed 's/^/LOG /'
sleep 20; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; adb shell input keyevent 4; sleep 3
echo "LOG rozkoukane: $(adb shell cat /data/data/$P/shared_prefs/nastaveni.xml | grep -c zk1)"
echo "LOG watchnext:"; adb shell content query --uri content://android.media.tv/watch_next_program --projection title:episode_title:watch_next_type:last_playback_position_millis:duration_millis:intent_uri:browsable | sed 's/^/LOG /'
# Rozbity soubor: 404 -> pokus o zachranu -> srozumitelne okno
adb logcat -c
adb shell am start -n $P/.PlayerActivity --es url http://10.0.2.2:8099/neni.mkv --es title "Rozbity" --es name "Rozbity.film.2001.CZ.mkv" --es ident zk2 --es type mkv
sleep 12; shot chyba
adb logcat -d | grep -E "AndroidRuntime|FATAL" | head | sed 's/^/LOG /'
# Detsky profil a pokracovani z plochy
adb shell am force-stop $P
adb logcat -d | grep -E "FATAL|WatchNext" | head | sed 's/^/LOG /'
pkill -f "http.server 8099" || true
