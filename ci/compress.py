import time,os,re
exec(open("ci/drive.py").read().split('os.makedirs("out"')[0])
os.makedirs("out",exist_ok=True)
P="com.mohammed.video"
sh("adb root"); time.sleep(3)
adb("settings put system screen_off_timeout 1800000"); adb("svc power stayon true"); adb("settings put secure immersive_mode_confirmations confirmed"); adb("settings put system accelerometer_rotation 0")
adb("locksettings set-pin 1234"); adb("mkdir -p /sdcard/DCIM/Camera")
def scan(): adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(3)
def push(names):
    for f in names: sh(f"adb push ci/{f} /sdcard/DCIM/Camera/{f}")
    scan()
def fetch(name,to): print(sh(f"adb pull /sdcard/Movies/MohammedVideo/{name} out/{to}").strip()[-80:])
for p in ["READ_MEDIA_VIDEO","READ_MEDIA_VISUAL_USER_SELECTED","POST_NOTIFICATIONS"]: adb(f"pm grant {P} android.permission.{p}")
sh("adb logcat -G 8M"); sh("adb logcat -c")
def texts():
    try: return [a for a,_,_ in nodes() if a]
    except Exception: return []
def waitfor(ts,limit):
    end=time.time()+limit; a=[]
    while time.time()<end:
        a=texts()
        for t in ts:
            if any(t in x for x in a): return t,a
        time.sleep(1.5)
    return None,a
def home(): adb("am force-stop "+P); adb(f"am start -n {P}/.MainActivity"); time.sleep(4)
def have(n): return f"_display_name={n}," in gallery().replace("\n",",\n")
OVER=["وفّرت","خلصنا"]
def step(s): print("=====",s,flush=True)
def studio():
    home(); tap("=الضغط",6); time.sleep(2.5)
    if not find("حدد الكل",2): tap("اضغط فيديوهات ثانية",6); time.sleep(2)
def choose(names):
    for n in names: tap(n,6); time.sleep(.6)
    tap("=التالي",5); time.sleep(1.5)
def opt(label,down=False):
    if down: adb("input swipe 540 1700 540 700 300"); time.sleep(1)
    ok=tap("="+label,4); time.sleep(.5); return ok

step("batch with delete"); push(["hdr.mp4","small.mp4","tight.mp4","upright.mp4","movie.mp4","phone.mp4"])
home(); shot("home"); studio(); shot("pick"); tap("حدد الكل",5); time.sleep(1); shot("all-picked"); tap("=التالي",5); time.sleep(1.5); shot("options")
opt("احذف القديم",True); shot("options-down"); t0=time.time(); tap("ابدأ الضغط",5); time.sleep(6); shot("queue1"); time.sleep(25); shot("queue2")
t,a=waitfor(["DENY","Deny"],900); print("took",round(time.time()-t0),"s"); shot("delete-asked"); print(a)
tap("=ALLOW",5) or tap("Allow",3); time.sleep(3); shot("batch-done"); print(texts())
g=gallery(); print(g)
check("old ones gone",not any(have(f+".mp4") for f in ["phone","movie","upright"])); check("copies there",all(have(f+"_compressed.mp4") for f in ["phone","movie","upright"]))
check("untouched ones stay",have("tight.mp4") and have("hdr.mp4"))
for f in ["phone","movie","upright"]: fetch(f+"_compressed.mp4","fast_"+f+".mp4")
time.sleep(4); check("does not ask twice",not find("DENY",2))

step("resize, 30 frames, silent"); push(["sixty.mp4"]); studio(); choose(["sixty.mp4"]); opt("480"); opt("30 كحد أقصى"); opt("بدون صوت"); opt("خلّ القديم",True); shot("custom"); tap("ابدأ الضغط",5); t,a=waitfor(OVER,400); shot("custom-done"); print(t,a); check("custom",t=="وفّرت"); fetch("sixty_compressed.mp4","custom.mp4")

step("target size, light sound"); push(["phone.mp4"]); studio(); choose(["phone.mp4"]); opt("حجم محدد"); time.sleep(.5); shot("target"); opt("الأصلية"); tap("MB",2) ; b=[x for x in nodes() if x[0] and "10 MB" in x[0]]
if b: r=b[0][2]; adb(f"input tap {(r[0]+r[2])//2} {(r[1]+r[3])//2}"); time.sleep(.5)
opt("أخف"); shot("target2"); tap("ابدأ الضغط",5); t,a=waitfor(OVER,400); shot("target-done"); print(t,a); check("target",t=="وفّرت"); fetch("phone_compressed (1).mp4","target.mp4") if have("phone_compressed (1).mp4") else fetch("phone_compressed.mp4","target.mp4"); print(gallery())

step("cancel then resume"); push(["movie.mp4"]); adb(f"run-as {P} true"); sh(f"adb shell rm -rf /data/data/{P}/shared_prefs/compress_options.xml"); studio(); choose(["phone.mp4","movie.mp4"]); tap("ابدأ الضغط",5); time.sleep(9); shot("before-cancel"); adb("input tap 540 2174"); time.sleep(4); shot("cancelled"); t,a=waitfor(["كمّل الباقي"],20); check("cancelled",bool(t)); print(a)
n=gallery().count("_compressed"); print(adb(f"ls /data/data/{P}/cache")); tap("كمّل الباقي",5); time.sleep(14); adb("am force-stop "+P); time.sleep(1); adb(f"am start -n {P}/.MainActivity"); time.sleep(4); tap("=الضغط",6); time.sleep(3); shot("after-kill"); print(texts()); check("kill is noticed",bool(find("توقف قبل",4)))
check("nothing half saved",gallery().count("_compressed")==n); tap("كمّل الباقي",5); t,a=waitfor(OVER,500); shot("resumed"); print(t,a); check("resumed",t=="وفّرت" and gallery().count("_compressed")==n+2)
tap("phone.mp4",5); time.sleep(1.5); shot("row-menu"); adb("input keyevent 4")

step("private folder"); adb("rm /sdcard/Movies/MohammedVideo/*"); scan(); home()
b=[x for x in nodes() if x[0]=="movie.mp4"]
def tile(n,long=False):
    b=[x for x in nodes() if x[0]==n]
    if not b: print("NOTILE",n); return
    r=b[-1][2]; x=(r[0]+r[2])//2; y=r[1]-150; adb(f"input swipe {x} {y} {x} {y} 900" if long else f"input tap {x} {y}"); time.sleep(1.2)
tile("movie.mp4",True); tile("phone.mp4"); shot("two-picked"); tap("للمجلد الآمن (",4); time.sleep(4); tap("=ALLOW",6); time.sleep(4); tap("افتح المجلد"); time.sleep(2); adb("input text 1234"); adb("input keyevent 66"); time.sleep(4)
before=vault().count(".json"); print("vault",before); tile("movie.mp4",True); tile("phone.mp4"); shot("vault-picked"); tap("=ضغط",4); time.sleep(2.5); shot("vault-options"); tap("ابدأ الضغط",5); time.sleep(6); shot("vault-queue"); adb("input keyevent 3"); time.sleep(2)
adb("cmd statusbar expand-notifications"); time.sleep(2); shot("notification"); adb("cmd statusbar collapse")
for _ in range(200):
    if vault().count(".json")>=before+2: break
    time.sleep(2)
time.sleep(4); check("private copies inside",vault().count(".json")==before+2); check("not in gallery","_compressed" not in gallery())
adb(f"am start -n {P}/.MainActivity"); time.sleep(4); shot("locked"); check("nothing private outside",not find("movie",2)); adb("input keyevent 4"); time.sleep(1.5); adb("input keyevent 4"); time.sleep(1.5); find("=الضغط",3) or adb(f"am start -f 0x04000000 -n {P}/.MainActivity"); time.sleep(2)
tap("=الضغط",6); time.sleep(3); shot("gallery-side"); check("gallery side hides them",not find("movie.mp4",2))
tap("رجوع",4); time.sleep(1.5); tap("المجلد الآمن",5); time.sleep(3); adb("input text 1234"); adb("input keyevent 66"); time.sleep(4); shot("vault-after"); tap("=الضغط",5); time.sleep(3); shot("vault-result"); tap("احذف القديمة",5); time.sleep(3); shot("vault-ask"); b=[x for x in nodes() if x[0] and x[0]=="احذف القديم"]
if b: r=b[-1][2]; adb(f"input tap {(r[0]+r[2])//2} {(r[1]+r[3])//2}")
time.sleep(3); shot("vault-cleared"); check("private originals gone",vault().count(".json")==before)
print(sh("adb logcat -d -s Compress:*"))
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-8000:]); check("no crash",P not in c)
