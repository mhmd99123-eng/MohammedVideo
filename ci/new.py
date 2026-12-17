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
adb("am force-stop "+P)
uid=adb(f"stat -c %u /data/data/{P}").strip()
open("ci/o.xml","w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="keep_controls" value="true" /></map>')
sh("adb push ci/o.xml /data/local/tmp/o.xml"); print(adb(f"su 0 cp /data/local/tmp/o.xml /data/data/{P}/shared_prefs/player_options.xml; su 0 chown {uid}:{uid} /data/data/{P}/shared_prefs/player_options.xml; su 0 chmod 660 /data/data/{P}/shared_prefs/player_options.xml; su 0 restorecon /data/data/{P}/shared_prefs/player_options.xml"))
adb(f"am start -n {P}/.MainActivity"); time.sleep(4)
def pp(w=.8): adb("input keyevent 85"); time.sleep(w)
def seen(): return [x for a,e,_ in nodes() for x in (a or e,) if x]
def options(): tap("خيارات المشغّل",6)
tap("long.mp4"); time.sleep(7); pp(); print("paused",seen())
options(); tap("ترجمة SRT",6); tap("اختيار ملف SRT",6); time.sleep(3); tap("test.srt",6); time.sleep(3); shot("captions")
options(); tap("ترجمة SRT",6); check("srt kept",bool(find("التوقيت",4))); tap("+0.5",3); check("timing",bool(find("0.5 ثانية تأخير",4))); tap("كبير",3); shot("subs-big"); adb("input keyevent 4"); time.sleep(1); shot("subs-result")
tap("حفظ لقطة",6); shot("shot1"); time.sleep(3); g=gallery(); check("frame saved","Pictures/Mohammed" in g); print([l for l in g.splitlines() if "Mohammed" in l])
options(); tap("تكرار مقطع",6); time.sleep(1); shot("loop"); pp(4); pp(); print("before end",seen()); tap("حدد النهاية",6); time.sleep(1); shot("loop-set"); print("loop",seen()); pp(9); pp(); print("after 9s",seen()); shot("loop-after"); tap("إيقاف التكرار",6); time.sleep(.6); shot("loop-off")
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
pinch(220,600); time.sleep(.5); shot("zoomed"); adb("input swipe 300 1500 700 1700 400"); time.sleep(.6); shot("panned"); pinch(600,150); time.sleep(.6); shot("unzoomed")
tap("الفيديو التالي",6); time.sleep(2.5); pp(); check("next works",bool(find("share1.mp4",6))); shot("next-done")
tap("الفيديو السابق",6); time.sleep(3); shot("ask"); check("asks",bool(find("وقفت عند",6))); tap("كمّل المشاهدة",6); time.sleep(1.5); shot("continued")
adb("input keyevent 3"); time.sleep(3); shot("floating"); w=sh("adb shell dumpsys activity activities"); check("floating window","mode=pinned" in w.lower()); print([l.strip()[:160] for l in w.splitlines() if "pinned" in l.lower()][:4])
adb(f"am start -n {P}/.MainActivity"); time.sleep(3); shot("home-floating"); tap("stay.mp4"); time.sleep(2.5); shot("other")
w=sh("adb shell dumpsys activity activities"); hist=[l.strip()[:120] for l in w.splitlines() if "PlayerActivity" in l and "Hist" in l]; print(hist); check("old floating closed",len(hist)==1)
time.sleep(4); adb("input keyevent 3"); time.sleep(1.5); adb(f"am start -n {P}/.MainActivity"); time.sleep(2); shot("return-finished")
adb("input keyevent 4"); time.sleep(2); shot("after-back")
tap("long.mp4"); time.sleep(3.5); tap("من البداية",6); time.sleep(2); pp()
adb("input motionevent DOWN 540 700")
for y in range(760,1300,60): adb(f"input motionevent MOVE 560 {y}")
time.sleep(.4); shot("pulling"); adb("input motionevent UP 560 1300"); time.sleep(.1); shot("leaving"); time.sleep(1.5); shot("home-back"); check("pulled closed",bool(find("فيديوهاتك",6)))
tap("long.mp4",long=True); tap("share1.mp4"); shot("picked"); tap("نقل للمجلد",4); time.sleep(4); shot("import"); tap("=ALLOW",6); time.sleep(.8); shot("import-done"); time.sleep(1); shot("import-done2")
g=gallery(); check("moved from inside","long.mp4" not in g and "share1.mp4" not in g and "stay.mp4" in g)
tap("افتح المجلد"); time.sleep(1.5); shot("lock-art"); adb("input keyevent 4"); time.sleep(1); shot("lock-art2"); tap("افتح بالبصمة",4); time.sleep(1.5); adb("input text 1234"); adb("input keyevent 66"); time.sleep(.5); shot("unlocking"); time.sleep(2.5); shot("vault")
tap("long.mp4"); time.sleep(4); pp(); tap("حفظ لقطة",6); time.sleep(3); pp(); adb("input keyevent 3"); time.sleep(2); shot("vault-home"); w=sh("adb shell dumpsys activity activities | grep -i 'mode=pinned'"); check("private video never floats",not w.strip())
g=gallery(); check("private frame stays private",g.count("Pictures/Mohammed")==1); check("private frame in folder",vault().count(".json")==3)
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-8000:]); check("no crash",P not in c)
adb("locksettings clear --old 1234"); adb(f"pm clear {P}"); adb("rm -rf /sdcard/DCIM/Camera/* /sdcard/Pictures/Mohammed"); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(2)
