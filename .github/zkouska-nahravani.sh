# Spusti se na pozadi sluzba nahravani (Android 14 hlida typ sluzby) a skonci srozumitelne bez prihlaseni?
P=cz.sperlich.webshare
adb root; sleep 3; adb wait-for-device
adb install -r zkouska/nova.apk > /dev/null
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell am start -W -n $P/.MainActivity > /dev/null; sleep 3; adb shell am force-stop $P
cat > /tmp/n.xml <<'X'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="fronta">[{&quot;id&quot;:&quot;a&quot;,&quot;uri&quot;:&quot;content://x&quot;,&quot;name&quot;:&quot;Zkouska.mkv&quot;,&quot;folder&quot;:&quot;/&quot;,&quot;private&quot;:true,&quot;size&quot;:1000,&quot;sent&quot;:0,&quot;state&quot;:&quot;WAITING&quot;,&quot;msg&quot;:&quot;&quot;}]</string></map>
X
adb push /tmp/n.xml /data/data/$P/shared_prefs/nahravani.xml > /dev/null
U=$(adb shell stat -c %u /data/data/$P); adb shell "chown $U:$U /data/data/$P/shared_prefs/nahravani.xml; restorecon /data/data/$P/shared_prefs/nahravani.xml"
adb logcat -c
adb shell am start -n $P/.MainActivity > /dev/null
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 1; adb shell dumpsys activity services $P | grep -m1 -E "isForeground=true.*" | sed 's/^/LOG sluzba /'; done
sleep 8
adb logcat -d | grep -E "FATAL|AndroidRuntime|WM-|ForegroundService|InvalidForeground" | head -30 | sed 's/^/LOG /'
echo "LOG fronta: $(adb shell cat /data/data/$P/shared_prefs/nahravani.xml)"
adb shell dumpsys notification --noredact | grep -E "android.title|android.text=" | sed 's/^/LOG /' | head
