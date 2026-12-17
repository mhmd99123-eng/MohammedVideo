import time,os
exec(open("ci/drive.py").read().split('os.makedirs("out"')[0])
os.makedirs("out",exist_ok=True); n=100
P="com.mohammed.video"
sh("adb root"); time.sleep(3)
adb("settings put system screen_off_timeout 1800000"); adb("svc power stayon true"); adb("settings put secure immersive_mode_confirmations confirmed"); adb("settings put system accelerometer_rotation 0")
adb("locksettings set-pin 1234")
adb("mkdir -p /sdcard/DCIM/Camera /sdcard/Download")
open("ci/test.srt","w").write("".join(f"{i+1}\n00:{i*3//60:02d}:{i*3%60:02d},000 --> 00:{(i*3+2)//60:02d}:{(i*3+2)%60:02d},500\nهذي جملة رقم {i+1} للتجربة\nالسطر الثاني\n\n" for i in range(45)))
for f in ["stay.mp4","share1.mp4","long.mp4"]: sh(f"adb push ci/{f} /sdcard/DCIM/Camera/{f}"); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(2)
sh("adb push ci/test.srt /sdcard/Download/test.srt"); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(3)
for p in ["READ_MEDIA_VIDEO","READ_MEDIA_VISUAL_USER_SELECTED"]: adb(f"pm grant {P} android.permission.{p}")
sh("adb logcat -c")
rec=None if True else subprocess.Popen('adb shell screenrecord --size 540x1200 --bit-rate 6000000 --time-limit 180 /sdcard/r2.mp4',shell=True)
adb(f"am start -n {P}/.MainActivity"); time.sleep(4); shot("home")
tap("ترتيب",1) if False else tap("الأحدث أولًا"); shot("sort-sheet"); adb("input keyevent 4"); time.sleep(1)
def controls():
    adb("input tap 540 1900"); time.sleep(.7)
def options(): controls(); adb("input tap 985 200"); time.sleep(1.2)
tap("long.mp4"); time.sleep(5); adb("input tap 540 1500; input tap 540 1500"); time.sleep(4)
options(); shot("options-sheet")
tap("ترجمة SRT",5); shot("subs-sheet"); tap("اختيار ملف SRT",5); time.sleep(3); shot("picker")
if not find("test.srt",4):
    tap("Show roots",3); tap("Downloads",4)
tap("test.srt",6); time.sleep(3); shot("captions"); 
controls(); time.sleep(.5); shot("captions-controls"); print([a for a,_,_ in nodes() if a])
options(); tap("ترجمة SRT",5); shot("subs-sheet2"); check("srt kept",bool(find("التوقيت",3))); tap("+0.5",3); tap("كبير",3); shot("subs-big"); adb("input keyevent 4"); time.sleep(1)
def at(x,y,w=1.2): adb(f"input tap {x} {y}"); time.sleep(w)
def up(): time.sleep(4.2); controls()
up(); at(856,206,.15); shot("shot1"); time.sleep(.3); shot("shot2"); time.sleep(2.5)
g=gallery(); check("frame saved","Pictures/Mohammed" in g); print([l for l in g.splitlines() if "Mohammed" in l])
up(); at(985,206); tap("تكرار مقطع",5); time.sleep(.4); shot("loop"); at(540,1261,3); up(); at(496,2168,.6); shot("loop-set"); time.sleep(9); controls(); shot("loop-after"); at(290,2168,.5); shot("loop-off")
dev=[l for l in adb("getevent -pl").split("add device") if "multi_touch_1\"" in l or "multi_touch_1 " in l or "Multi-touch" in l]; print("DEV",dev[:1])
ev=re.search(r"/dev/input/event\d+",(dev or ["/dev/input/event1"])[0])[0]
def pinch(a,b):
    E=lambda t,c,v: f"sendevent {ev} {t} {c} {v}"
    X=lambda v:int(v*32767/1080); Y=lambda v:int(v*32767/2400)
    L=[]
    for i in range(0,21):
        h=a+(b-a)*i/20
        for sl,yy in ((0,1200-h),(1,1200+h)):
            L.append(E(3,47,sl))
            if i==0: L+= [E(3,57,sl+10),E(3,58,512)]
            L+= [E(3,53,X(540)),E(3,54,Y(yy))]
        if i==0: L.append(E(1,330,1))
        L.append(E(0,0,0)); L.append("sleep 0.02")
    for sl in (0,1): L+= [E(3,47,sl),E(3,58,0),E(3,57,4294967295)]
    L+= [E(1,330,0),E(0,0,0)]
    open("ci/p.sh","w").write("\n".join(L)); sh("adb push ci/p.sh /sdcard/p.sh"); print(adb("su 0 sh /sdcard/p.sh")[:300])
time.sleep(4); pinch(220,600); shot("zoomed"); adb("input swipe 300 1200 700 1400 400"); time.sleep(.6); shot("panned"); pinch(600,150); time.sleep(.6); shot("unzoomed")
up(); at(895,1261,.05); shot("next"); time.sleep(3); controls(); shot("next-done"); 
up(); at(180,1261,3.5); shot("ask"); check("asks",bool(find("وقفت عند",4))); tap("كمّل المشاهدة",4); time.sleep(1.5); shot("continued")
adb("input keyevent 3"); time.sleep(3); shot("floating"); w=sh("adb shell dumpsys activity activities"); check("floating window","pinned" in w.lower()); print([l.strip() for l in w.splitlines() if "pinned" in l.lower()][:4])
time.sleep(3); shot("floating2")
adb(f"am start -n {P}/.MainActivity"); time.sleep(3); shot("home-floating"); tap("stay.mp4"); time.sleep(3); shot("other"); 
w=sh("adb shell dumpsys activity activities"); check("old floating closed","windowingmode=pinned" not in w.lower()); print([l.strip() for l in w.splitlines() if "PlayerActivity" in l and "Hist" in l])
adb("input keyevent 4"); time.sleep(2); shot("after-back")
tap("long.mp4"); time.sleep(3.5); tap("من البداية",4); time.sleep(2)
adb("input motionevent DOWN 540 900")
for y in range(960,1500,60): adb(f"input motionevent MOVE {560} {y}")
time.sleep(.4); shot("pulling"); adb("input motionevent UP 560 1500"); time.sleep(.1); shot("leaving"); time.sleep(1.5); shot("home-back"); check("pulled closed",bool(find("فيديوهاتك",4)))
tap("long.mp4",long=True); tap("share1.mp4"); shot("picked"); tap("نقل للمجلد",4); time.sleep(4); shot("import"); tap("=ALLOW",6); time.sleep(.8); shot("import-done"); time.sleep(1); shot("import-done2")
g=gallery(); check("moved from inside","long.mp4" not in g and "share1.mp4" not in g and "stay.mp4" in g)
tap("افتح المجلد"); time.sleep(1.5); shot("lock-art"); adb("input keyevent 4"); time.sleep(1); shot("lock-art2"); tap("افتح بالبصمة",4); time.sleep(1.5); adb("input text 1234"); adb("input keyevent 66"); time.sleep(.5); shot("unlocking"); time.sleep(2.5); shot("vault")
tap("long.mp4"); time.sleep(3.5); up(); at(856,206,3); adb("input keyevent 3"); time.sleep(2); shot("vault-home"); w=sh("adb shell dumpsys activity activities | grep -i 'mode=pinned'"); check("private video never floats",not w.strip())
g=gallery(); check("private frame stays private",g.count("Pictures/Mohammed")==1); check("private frame in folder",vault().count(".json")==3)
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-8000:]); check("no crash",P not in c)
adb("locksettings clear --old 1234"); adb(f"pm clear {P}"); adb("rm -rf /sdcard/DCIM/Camera/* /sdcard/Pictures/Mohammed"); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(2)
