# Vydavana verze v emulatoru televize: telefon posle stanici (zasifrovane), TV ji hraje, prepina a zvladne vypadek.
P=cz.sperlich.webshare
adb root; sleep 3; adb wait-for-device
adb install -r zkouska/nova.apk > /dev/null
adb shell am start -W -n $P/.MainActivity > /dev/null; sleep 6; adb shell am force-stop $P
H=$(printf 'k%.0s' $(seq 40) | sha256sum | cut -d' ' -f1)
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"telefony\">{&quot;$H&quot;:&quot;Zkouska&quot;}</string></map>" > /tmp/p.xml
adb push /tmp/p.xml /data/data/$P/shared_prefs/parovani.xml > /dev/null
U=$(adb shell stat -c %u /data/data/$P); adb shell "chown $U:$U /data/data/$P/shared_prefs/parovani.xml; restorecon /data/data/$P/shared_prefs/parovani.xml"
adb logcat -c; adb shell am start -W -n $P/.MainActivity > /dev/null; sleep 6
adb forward tcp:8765 tcp:8765
pip install -q cryptography --break-system-packages 2>&1 | tail -1
cat > /tmp/t.py <<'X'
import json,base64,hashlib,os,time,urllib.request,subprocess
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import serialization as s
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
def call(p,b=None):
    r=urllib.request.Request('http://127.0.0.1:8765'+p,data=None if b is None else json.dumps(b).encode(),headers={'X-PvS-Klic':'k'*40})
    return json.loads(urllib.request.urlopen(r,timeout=15).read())
b64=lambda b:base64.b64encode(b).decode()
def seal(text):
    k=call('/disk/key')['key']; me=ec.generate_private_key(ec.SECP256R1()); z=me.exchange(ec.ECDH(),s.load_der_public_key(base64.b64decode(k))); iv=os.urandom(12)
    return {'key':b64(me.public_key().public_bytes(s.Encoding.DER,s.PublicFormat.SubjectPublicKeyInfo)),'iv':b64(iv),'data':b64(AESGCM(hashlib.sha256(z).digest()).encrypt(iv,text.encode(),None))}
def shot(x): subprocess.run(['bash','-c',f"adb exec-out screencap -p > /tmp/s.png; ffmpeg -loglevel error -y -i /tmp/s.png -vf scale=960:-1 -q:v 5 zkouska/{x}.jpg"])
def st(x):
    r=call('/status'); print('LOG',x,{a:r.get(a) for a in ('active','playing','buffering','pos','dur','title','error') if a in r},flush=True); return r
def play(id,name,url,real,typ='m3u8'):
    print('LOG play',name,call('/play',{'url':'tv:','ident':'tv:'+id,'title':name,'type':typ,'live':seal(json.dumps({'station':json.dumps({'id':id,'name':name,'url':url}),'url':real}))}),flush=True)
    for _ in range(5): time.sleep(2); r=st(name)
key=lambda k:subprocess.run(['adb','shell','input','keyevent',str(k)])
ct=json.loads(urllib.request.urlopen('https://api.ceskatelevize.cz/video/v1/playlist-live/v1/stream-data/channel/CH_24?canPlayDrm=false&streamType=hls&quality=web&maxQualityCount=5').read())['streamUrls']['main']
play('ct24','ČT24','ct:CH_24',ct); shot('1-ct24')
key(19); time.sleep(9); st('sipka nahoru'); shot('2-dalsi')
key(20); key(20); time.sleep(9); st('dvakrat dolu, ma byt CT2'); [key(19) for _ in range(5)]; time.sleep(9); st('petkrat nahoru, ma byt CT art... TV Polar')
# Mrtvy odkaz: appka si ma vyzadat novy sama.
play('ct1','ČT1','ct:CH_1','https://example.com/neni.m3u8'); shot('3-novy-odkaz')
play('mnau','Mňau TV','https://5ca49f2417d90.streamlock.net/mnau/livestream/playlist.m3u8','https://5ca49f2417d90.streamlock.net/mnau/livestream/playlist.m3u8')
key(23); time.sleep(2); shot('4-ovladani')
play('nic','Nefunkční','https://example.com/neni.m3u8','https://example.com/neni.m3u8'); time.sleep(14); shot('5-nefunkcni')
X
python3 /tmp/t.py || true
adb logcat -d | grep -E "FATAL|AndroidRuntime|Playback error|PlaybackException" | head -30 | cut -c1-220 | sed 's/^/LOG /'
echo "LOG v rozkoukanych: $(adb shell grep -c 'tv:' /data/data/$P/shared_prefs/nastaveni.xml)"
