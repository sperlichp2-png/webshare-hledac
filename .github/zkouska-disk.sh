# Vydavana verze v emulatoru televize: disk prijde z telefonu zasifrovany, video se hraje pres SFTP ze skutecneho OpenSSH.
P=cz.sperlich.webshare
shot() { adb exec-out screencap -p > /tmp/s.png; ffmpeg -loglevel error -y -i /tmp/s.png -vf scale=960:-1 -q:v 5 zkouska/$1.jpg; }
sudo useradd -m nas; echo 'nas:Zkusebni-heslo1' | sudo chpasswd
printf 'PasswordAuthentication yes\nKbdInteractiveAuthentication no\n' | sudo tee /etc/ssh/sshd_config.d/01-zkouska.conf > /dev/null
sudo systemctl restart ssh || sudo service ssh restart
sudo mkdir -p "/home/nas/Seriály"
ffmpeg -loglevel error -y -f lavfi -i testsrc=size=1280x720:rate=25,noise=alls=25:allf=t -f lavfi -i sine=440 -t 400 -c:v libx264 -preset ultrafast -b:v 8M -maxrate 9M -bufsize 16M -pix_fmt yuv420p -c:a ac3 /tmp/v.mkv
python3 - <<'X' > /tmp/v.srt
for i in range(40): print(f"{i+1}\n00:{i//6:02d}:{i%6*10:02d},000 --> 00:{i//6:02d}:{i%6*10+9:02d},000\nTitulky z disku {i*10} s\n")
X
sudo cp /tmp/v.mkv "/home/nas/Seriály/Vlak č. 5 [S01E01].mkv"; sudo cp /tmp/v.srt "/home/nas/Seriály/Vlak č. 5 [S01E01].cs.srt"; sudo cp /tmp/v.mkv "/home/nas/Seriály/Vlak č. 5 [S01E02].mkv"
sudo chown -R nas "/home/nas/Seriály"; ls -l /tmp/v.mkv | sed 's/^/LOG /'
adb root; sleep 3; adb wait-for-device
adb install -r zkouska/nova.apk > /dev/null
adb shell am start -W -n $P/.MainActivity > /dev/null; sleep 6; adb shell am force-stop $P
H=$(printf 'k%.0s' $(seq 40) | sha256sum | cut -d' ' -f1)
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"telefony\">{&quot;$H&quot;:&quot;Zkouska&quot;}</string></map>" > /tmp/p.xml
adb push /tmp/p.xml /data/data/$P/shared_prefs/parovani.xml > /dev/null
U=$(adb shell stat -c %u /data/data/$P); adb shell "chown $U:$U /data/data/$P/shared_prefs/parovani.xml; restorecon /data/data/$P/shared_prefs/parovani.xml"
adb logcat -c
adb shell am start -W -n $P/.MainActivity > /dev/null; sleep 6
adb forward tcp:8765 tcp:8765
pip install -q cryptography --break-system-packages 2>&1 | tail -1
cat > /tmp/t.py <<'X'
import json,base64,hashlib,os,sys,time,urllib.request,urllib.parse,subprocess
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives import serialization as s
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
def call(p,b=None,key='k'*40):
    r=urllib.request.Request('http://127.0.0.1:8765'+p,data=None if b is None else json.dumps(b).encode(),headers={'X-PvS-Klic':key})
    return json.loads(urllib.request.urlopen(r,timeout=15).read())
b64=lambda b:base64.b64encode(b).decode()
print('LOG cizi telefon',call('/disk/key',key='x'*40).get('pair'))
k=call('/disk/key')['key']
me=ec.generate_private_key(ec.SECP256R1())
z=me.exchange(ec.ECDH(),s.load_der_public_key(base64.b64decode(k)))
iv=os.urandom(12)
d={'name':'NAS','host':'10.0.2.2','port':22,'user':'nas','pass':'Zkusebni-heslo1','dir':''}
box={'key':b64(me.public_key().public_bytes(s.Encoding.DER,s.PublicFormat.SubjectPublicKeyInfo)),'iv':b64(iv),'data':b64(AESGCM(hashlib.sha256(z).digest()).encrypt(iv,json.dumps([d]).encode(),None))}
i=hashlib.sha256(b'nas@10.0.2.2:22').hexdigest()[:12]
n='Vlak č. 5 [S01E01].mkv'
u='sftp://'+i+urllib.parse.quote('/home/nas/Seriály/'+n)
shot=lambda x:subprocess.run(['bash','-c',f"adb exec-out screencap -p > /tmp/s.png; ffmpeg -loglevel error -y -i /tmp/s.png -vf scale=960:-1 -q:v 5 zkouska/{x}.jpg"])
t=time.time()
print('LOG play',call('/play',{'url':u,'ident':u,'title':'Vlak S01E01','name':n,'type':'mkv','size':1,'disk':box}))
def st(x):
    r=call('/status'); print('LOG',x,round(time.time()-t,1),{a:r.get(a) for a in ('active','playing','buffering','pos','position','dur','duration','title','error') if a in r},flush=True); return r
for _ in range(12):
    time.sleep(1.5); st('start')
shot('hraje')
for c in sys.argv[1:]: print('LOG cmd',call('/cmd',json.loads(c)))
for _ in range(8): time.sleep(1); st('skok')
shot('skok')
subprocess.run('sudo pkill -f "sshd: nas"; sudo pkill -f "sshd-session: nas"',shell=True)
print('LOG spojeni shozeno')
for _ in range(14): time.sleep(3); st('vypadek')
shot('vypadek')
X
python3 /tmp/t.py '{"cmd":"seek","value":250000}' || true
adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; adb shell input keyevent 4; sleep 2
adb logcat -d | grep -E "FATAL|AndroidRuntime|Playback error|ExoPlaybackException|DataSourceException|jsch|JSch" | head -30 | sed 's/^/LOG /'
echo "LOG heslo v logu: $(adb logcat -d | grep -c Zkusebni-heslo1), v nastaveni: $(adb shell grep -rl Zkusebni-heslo1 /data/data/$P | wc -l)"
echo "LOG pozice: $(adb shell grep -c sftp /data/data/$P/shared_prefs/nastaveni.xml)"
