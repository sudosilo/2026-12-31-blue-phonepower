import subprocess as S,re,time,json,urllib.request as U,os
O='results/';os.makedirs(O,exist_ok=True);log=open(O+'log.txt','w')
def say(*a): print(*a,flush=True);print(*a,file=log,flush=True)
def adb(*a):
    try: return S.run(['adb',*a],capture_output=True,text=True,timeout=40).stdout
    except S.TimeoutExpired: say('adb slow',*a); return ''
def shot(n):
    try: open(O+n+'.png','wb').write(S.run(['adb','exec-out','screencap','-p'],capture_output=True,timeout=30).stdout)
    except Exception as e: say('no shot',n)
def nodes():
    for _ in range(5):
        adb('shell','uiautomator','dump','/sdcard/u.xml');x=adb('shell','cat','/sdcard/u.xml')
        if '<node' in x: return x
        time.sleep(2)
    return ''
def tap(t):
    for _ in range(4):
        m=re.search(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(t),nodes(),re.I)
        if m:
            a=list(map(int,m.groups()));adb('shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2));say('tapped',t);return True
        time.sleep(2)
    say('NOT FOUND',t);return False
def api(u,b,t=None):
    r=U.Request('http://127.0.0.1:8099'+u,json.dumps(b).encode(),{'Content-Type':'application/json',**({'Authorization':'Bearer '+t} if t else {})})
    try: x=U.urlopen(r,timeout=20).read();return json.loads(x) if x else None
    except U.HTTPError as e: return {'err':e.read().decode()}
def rpc(f,b,t=None): return api('/rest/v1/rpc/phonepower_'+f,b,t)
def fleet(tag,T):
    f=rpc('fleet',{},T);d=f['devices'][0] if f.get('devices') else {}
    say(tag,'| online',d.get('online'),'note',repr(d.get('note')),'src',d.get('source'));return f
try:
    T=api('/auth/v1/signup',{'email':'a@b.c','password':'longpassword'})['access_token']
    c=rpc('code',{},T)['code']
    say('install',adb('install','-r','t.apk').strip());adb('logcat','-c');adb('logcat','-G','8M')
    adb('shell','pm','grant','app.phonepower','android.permission.CAMERA')
    adb('shell','pm','grant','app.phonepower','android.permission.RECORD_AUDIO')
    adb('shell','pm','grant','app.phonepower','android.permission.POST_NOTIFICATIONS')
    adb('shell','am','start','-a','android.intent.action.VIEW','-d','phonepower://join/'+c);time.sleep(8);shot('1-join');tap('Join');time.sleep(6)
    tap('Allow');time.sleep(2)
    adb('shell','am','start','-n','app.phonepower/.MainActivity');time.sleep(2)   # ensure the meter service is up
    did=None
    for i in range(16):
        time.sleep(5);f=fleet('wait',T)
        if f.get('devices'): did=f['devices'][0]['id']
        if did and f['devices'][0]['source']=='app': break
    shot('2-running')
    # push each control to all phones; confirm the phone runs it (note comes back)
    for act,param in [('torch_on',None),('vol_up',None),('vibrate',None),('ring',None),('media_play',None),
                      ('wake',None),('lock',None),('mute',None),('open','https://mohave.wtf'),
                      ('rec_start','8'),('camera_back',None)]:
        body={'p_do':act}; 
        if param:body['p_param']=param
        r=rpc('act',body,T);say('push',act,'->',r if isinstance(r,dict) and r.get('err') else 'id '+str(r))
        # wait up to ~14s for the phone to pick it up and report the note
        seen=False
        for _ in range(7):
            time.sleep(2);f=rpc('fleet',{},T);n=f['devices'][0].get('note') if f.get('devices') else None
            if n: say('   note:',repr(n));seen=True;break
        if not seen: say('   (no note seen)')
    time.sleep(6)
    # recordings/photos on disk?
    say('files',adb('shell','run-as','app.phonepower','ls','-l','files','..','2>/dev/null') or adb('shell','ls','-l','/sdcard/Android/data/app.phonepower/files/Movies'))
    shot('3-after')
except Exception as e:
    import traceback;say(traceback.format_exc())
# ship logs
lg='\n'.join(l for l in adb('logcat','-d').splitlines() if re.search('phonepower|AndroidRuntime|FATAL|CameraManager|MediaRecorder',l))
open(O+'logcat.txt','w').write(lg[-40000:])
