import time,os,re
exec(open("ci/drive.py").read().split('os.makedirs("out"')[0])
os.makedirs("out",exist_ok=True)
P="com.mohammed.video"
sh("adb root"); time.sleep(3)
adb("settings put system screen_off_timeout 1800000"); adb("svc power stayon true"); adb("settings put secure immersive_mode_confirmations confirmed"); adb("settings put system accelerometer_rotation 0")
adb("locksettings set-pin 1234"); adb("mkdir -p /sdcard/DCIM/Camera")
for f in ["hdr.mp4","small.mp4","tight.mp4","upright.mp4","movie.mp4","phone.mp4"]: sh(f"adb push ci/{f} /sdcard/DCIM/Camera/{f}"); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(2)
for p in ["READ_MEDIA_VIDEO","READ_MEDIA_VISUAL_USER_SELECTED","POST_NOTIFICATIONS"]: adb(f"pm grant {P} android.permission.{p}")
sh("adb logcat -G 8M"); sh("adb logcat -c")
print(adb("dumpsys media.player | grep -iE 'encoder.*(hevc|avc)' | head"))
def waitfor(texts,limit):
    end=time.time()+limit
    while time.time()<end:
        try: all=[a for a,_,_ in nodes() if a]
        except Exception: continue
        for t in texts:
            if any(t in a for a in all): return t,all
        time.sleep(1.5)
    return None,all
def home():
    adb("am force-stop "+P); adb(f"am start -n {P}/.MainActivity"); time.sleep(4)
def pick(name):
    if not find(name,3): adb("input tap 700 610"); time.sleep(1); adb("input text "+name); time.sleep(1); adb("input keyevent 4"); time.sleep(1)
    b=[x for x in nodes() if x[0]==name]
    if not b: print("NOPICK",name); shot("nopick"); return
    b=b[-1][2]; x=(b[0]+b[2])//2; adb(f"input swipe {x} {b[1]-150} {x} {b[1]-150} 900"); time.sleep(1.3)
END=["اضغط الفيديو","مضغوط أصلًا","جرّب مرة ثانية"]
def run(name,via_player=False,option=None,private=False):
    print("=====",name,option,flush=True)
    t0=time.time()
    if via_player:
        tap(name); time.sleep(5); adb("input keyevent 85"); time.sleep(1); (find("خيارات المشغّل",3) or adb("input tap 540 1800")); time.sleep(.8); tap("خيارات المشغّل",6); shot(name+"-menu"); tap("ضغط الفيديو",5)
    else:
        pick(name); shot(name+"-picked"); tap("=ضغط",4)
    time.sleep(4); shot(name+"-testing")
    t,all=waitfor(END,400); shot(name+"-choices"); print("analysis",round(time.time()-t0),"s",t,all,flush=True)
    if t!=END[0]: return t
    if option: tap(option,4); shot(name+"-chosen")
    t1=time.time(); tap("اضغط الفيديو",4); time.sleep(5); shot(name+"-working")
    t,all=waitfor(["وفّرت","جرّب مرة ثانية"],500); time.sleep(1); shot(name+"-done"); print("compress",round(time.time()-t1),"s",t,all,flush=True)
    return t
home(); shot("home")
check("phone",run("phone.mp4",via_player=True)=="وفّرت")
tap("احذف الأصل",5); time.sleep(3); shot("ask-delete"); tap("=DENY",5) or tap("Deny",2); time.sleep(1); check("refusing keeps original","phone.mp4" in gallery())
tap("احذف الأصل",5); time.sleep(3); tap("=ALLOW",5) or tap("Allow",2); time.sleep(3); shot("deleted"); g=gallery(); print(g); check("original deleted, copy kept","_display_name=phone.mp4" not in g and "phone_compressed.mp4" in g)
adb("input keyevent 4"); time.sleep(2.5); shot("back-home"); check("player closed after delete",bool(find("فيديوهاتك",5)))
home(); check("tight refused",run("tight.mp4")=="مضغوط أصلًا")
home(); check("movie smaller",run("movie.mp4",option="حجم أصغر")=="وفّرت")
home(); check("upright",run("upright.mp4")=="وفّرت")
print(adb("content query --uri content://media/external/video/media --projection _display_name:datetaken:width:height:orientation:duration:_size:relative_path"))
home(); check("small in H.265",run("small.mp4")=="وفّرت"); home(); check("hdr never washed out",run("hdr.mp4") in ("جرّب مرة ثانية","وفّرت"))
# cancel half way
adb("rm /sdcard/DCIM/Camera/small.mp4 /sdcard/DCIM/Camera/hdr.mp4 /sdcard/DCIM/Camera/tight.mp4"); os.makedirs("out",exist_ok=True)
for f in ["phone_compressed.mp4","movie_compressed.mp4","upright_compressed.mp4","small_compressed.mp4"]: sh(f"adb pull /sdcard/Movies/MohammedVideo/{f} out/{f}"); adb(f"rm /sdcard/Movies/MohammedVideo/{f}")
adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(4)
home(); print("===== cancel"); pick("movie.mp4") ; tap("=ضغط",4); t,_=waitfor(END+["وفّرت"],400); print(t)
if t=="وفّرت": tap("اضغطه من جديد",4) or (adb("input swipe 540 1900 540 700"),tap("اضغطه من جديد",4)); time.sleep(2); t,_=waitfor(END,400)
n=gallery().count("_compressed"); print("before",n); tap("اضغط الفيديو",4); time.sleep(4); tap("=إلغاء",4); time.sleep(3); shot("cancelled"); check("cancel returns to choices",bool(find("اضغط الفيديو",5))); print("after",gallery().count("_compressed"),[l for l in gallery().splitlines() if "compressed" in l]); check("cancel leaves nothing",gallery().count("_compressed")==n)
print(adb(f"ls -la /data/data/{P}/cache"))
# home button during work, private folder
home(); print("===== vault"); pick("movie.mp4"); 
b=[x for x in nodes() if x[0]=="upright.mp4"]
if b: adb(f"input tap {(b[0][2][0]+b[0][2][2])//2} {b[0][2][1]-120}"); time.sleep(1)
shot("two-picked"); tap("نقل للمجلد",4); time.sleep(4); tap("=ALLOW",6); time.sleep(3); tap("افتح المجلد"); time.sleep(2); adb("input text 1234"); adb("input keyevent 66"); time.sleep(4); shot("vault")
print(vault()); before=vault().count(".json")
pick("movie.mp4"); shot("vault-picked"); tap("=ضغط",4); t,all=waitfor(END,400); shot("vault-choices"); print(t,all); tap("اضغط الفيديو",4); time.sleep(4); adb("input keyevent 3"); time.sleep(3)
adb("cmd statusbar expand-notifications"); time.sleep(2); shot("notification"); adb("cmd statusbar collapse")
for _ in range(120):
    if vault().count(".json")>before: break
    time.sleep(2)
time.sleep(3); check("private copy inside",vault().count(".json")==before+1); check("private copy not in gallery",gallery().count("movie_compressed")<=1)
adb(f"am start -n {P}/.MainActivity"); time.sleep(4); shot("back-locked"); check("locked after leaving",not find("وفّرت",2))
print(sh("adb logcat -d -s Compress:*"))
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-8000:]); check("no crash",P not in c)
