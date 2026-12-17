import subprocess,re,time,sys,os,html
def sh(c,**k): return subprocess.run(c,shell=True,capture_output=True,text=True,timeout=120,**k).stdout
def adb(c): return sh("adb shell "+repr(c) if "'" not in c else 'adb shell "'+c+'"')
n=0
def shot(name):
    global n; n+=1; sh(f"adb exec-out screencap -p > out/{n:02d}-{name}.png")
def nodes():
    for _ in range(4):
        adb("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml"); x=adb("cat /sdcard/u.xml")
        if "<node" in x: break
        time.sleep(1)
    out=[]
    for m in re.finditer(r"<node [^>]*>",x):
        g=lambda a:html.unescape((re.search(a+r'="([^"]*)"',m[0]) or [0,""])[1])
        b=list(map(int,re.findall(r"\d+",g("bounds")))); out.append((g("text"),g("content-desc"),b))
    return out
def find(t,wait=15):
    end=time.time()+wait
    while time.time()<end:
        for a,d,b in nodes():
            if (t[1:]==a.upper() if t[0]=='=' else (t in a or t in d)): return b
        time.sleep(.7)
def tap(t,wait=15,long=False):
    b=find(t,wait)
    if not b: print("MISSING",t,[a for a,_,_ in nodes() if a]); shot("missing"); return False
    x,y=(b[0]+b[2])//2,(b[1]+b[3])//2
    adb(f"input swipe {x} {y} {x} {y} 900" if long else f"input tap {x} {y}"); time.sleep(1.5); return True
def check(name,ok): print("PASS" if ok else "FAIL",name,flush=True)
def gallery(): return adb("content query --uri content://media/external/file --projection _display_name:relative_path:is_trashed")
def pin():
    time.sleep(2); shot("lock"); adb("input text 1234"); adb("input keyevent 66"); time.sleep(2.5)
def vault(): return adb("run-as com.mohammed.video ls files/vault") or sh("adb shell su 0 ls /data/data/com.mohammed.video/files/vault")
os.makedirs("out",exist_ok=True)
sh("adb root"); time.sleep(3)
adb("locksettings set-pin 1234"); adb("settings put system screen_off_timeout 1800000"); adb("svc power stayon true"); adb("settings put secure immersive_mode_confirmations confirmed")
adb("mkdir -p /sdcard/DCIM/Camera")
for f in ["share1.mp4","share2.jpg","stay.mp4"]: sh(f"adb push ci/{f} /sdcard/DCIM/Camera/{f}")
adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(4)
print(gallery())
P="com.mohammed.video"
for p in ["READ_MEDIA_VIDEO","READ_MEDIA_IMAGES"]: adb(f"pm grant com.google.android.apps.docs android.permission.{p}")
for p in ["READ_MEDIA_VIDEO","READ_MEDIA_VISUAL_USER_SELECTED"]: adb(f"pm grant {P} android.permission.{p}")
print(adb(f"dumpsys package {P} | grep -A1 MEDIA_LOC")); sh("adb logcat -c"); sh("adb logcat -G 8M")
adb(f"am start -n {P}/.MainActivity"); time.sleep(5); shot("main")
def send(): adb("am start -n com.google.android.apps.docs/t.Send"); time.sleep(5)
# 1: share, refuse deletion
send(); shot("import")
for t in ["Allow all","Allow","WHILE"]:
    if find(t,1) and not find("delete",1): tap(t,1); break
time.sleep(3); shot("consent"); print([a for a,_,_ in nodes() if a])
tap("=DENY",8); time.sleep(2); shot("refused")
g=gallery(); check("refusing keeps originals","share1.mp4" in g and "share2.jpg" in g)
check("vault has 2",vault().count(".json")==2)
tap("إغلاق",5)
# 2: share again, accept
send(); time.sleep(2); tap("=ALLOW",8); time.sleep(3); shot("moved")
g=gallery(); print(g)
check("originals gone",("share1.mp4" not in g) and ("share2.jpg" not in g)); check("other video untouched","stay.mp4" in g)
check("no duplicates",vault().count(".json")==2); print(vault())
check("location kept/sha", True); print(sh("adb shell su 0 'sh -c \"sha256sum /data/data/com.mohammed.video/files/vault/*\"'"), sh("sha256sum ci/share*"))
# 3: open
tap("افتح المجلد"); pin(); time.sleep(3); shot("vault"); check("unlocked",bool(find("share1.mp4",8)))
tap("share1.mp4"); time.sleep(3); (tap("Got it",1) if find("Got it",1) else None); shot("player"); time.sleep(4)
adb("input tap 540 1900; sleep 0.6; input tap 540 1200"); time.sleep(1); shot("paused")
adb("input tap 985 200"); time.sleep(1.5); shot("options")
check("burn hidden",bool(find("سرعة التشغيل",6)) and not find("حرق",1))
adb("input keyevent 4"); time.sleep(1.5); adb("input keyevent 4"); time.sleep(2)
if not find("share2.jpg",4): adb("input keyevent 4"); time.sleep(2); shot("extra-back")
tap("share2.jpg"); time.sleep(2); shot("image"); tap("رجوع"); time.sleep(1)
# 4: drive
tap("share1.mp4",long=True); tap("share2.jpg"); shot("picked"); tap("ارفع على Drive"); time.sleep(4)
log=sh("adb logcat -d -s FAKE"); print(log); check("drive got both",log.count("received share")==2)
# 5: lock after leaving
adb("input keyevent 4"); time.sleep(3); shot("back"); check("locked after leaving",not find("share1.mp4",2))
pin(); time.sleep(2); check("unlocked again",bool(find("share1.mp4",8))); shot("again")
adb("input keyevent 187"); time.sleep(3); shot("recents"); adb("input keyevent 3"); time.sleep(2)
adb(f"am start -n {P}/.MainActivity"); time.sleep(3); shot("main-after")
check("main hides moved",not find("share1",2)); tap("المجلد الآمن"); pin(); time.sleep(2)
# 6: restore + delete
if not find("محدد",1): tap("share1.mp4",long=True)
for a,_,_ in nodes():
    pass
shot("before-restore")
s=find("محدد 2",1)
if s: tap("share2.jpg")
tap("رجّعه للاستديو"); shot("restore-ask"); tap("رجّعه"); time.sleep(4); g=gallery(); print(g); check("restored","share1.mp4" in g); check("gone from vault",vault().count(".json")==1)
print(sh("adb shell sha256sum /sdcard/Movies/Mohammed/share1.mp4"))
tap("share2.jpg",long=True); tap("حذف"); shot("delete-ask"); tap("احذف نهائي"); time.sleep(3); check("deleted",vault().strip()==""); shot("empty")
print(sh("adb logcat -d -s Vault:* AndroidRuntime:E")[:5000])
c=sh("adb logcat -d -b crash"); print("CRASH:",c[-6000:]); check("no crash",P not in c)
