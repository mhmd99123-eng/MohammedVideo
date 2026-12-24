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

step("moved away"); push(["upright.mp4","movie.mp4"]); studio(); choose(["movie.mp4","upright.mp4"]); tap("ابدأ الضغط",5); t,a=waitfor(OVER,400); print(t,a); check("compressed",t=="وفّرت")
home(); tap("=الضغط",6); time.sleep(3); shot("list-kept"); check("list kept",bool(find("movie.mp4",4)))
def tile(n,long=False):
    b=[x for x in nodes() if x[0]==n]
    if not b: print("NOTILE",n); return
    r=b[-1][2]; x=(r[0]+r[2])//2; y=r[1]-150; adb(f"input swipe {x} {y} {x} {y} 900" if long else f"input tap {x} {y}"); time.sleep(1.2)
adb("rm /sdcard/Movies/MohammedVideo/*"); scan(); home(); tile("movie.mp4",True); tap("للمجلد الآمن (",4); time.sleep(4); tap("=ALLOW",6); time.sleep(4); shot("moved")
home(); tap("=الضغط",6); time.sleep(3); shot("list-after-move"); check("moved one forgotten",not find("movie.mp4",2) and bool(find("upright.mp4",3)))
print(sh("adb logcat -d -s Compress:*"))
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-8000:]); check("no crash",P not in c)
