const {Pool}=require('pg'),http=require('http'),c=require('crypto');
const P=new Pool({host:'127.0.0.1',port:5432,user:'postgres',password:'x'});const T={},R={};
const mk=u=>{const t=c.randomUUID(),r=c.randomUUID();T[t]=u;R[r]=u;return{access_token:t,refresh_token:r,expires_in:3600,user:{email:u.email}}};
http.createServer(async(q,s)=>{s.setHeader('Access-Control-Allow-Origin','*');s.setHeader('Access-Control-Allow-Headers','*');
if(q.method=='OPTIONS')return s.end();let b='';for await(const x of q)b+=x;b=JSON.parse(b||'{}');const out=(n,o)=>{s.writeHead(n);s.end(o==null?'':JSON.stringify(o))};
const u=q.url;try{
if(u.startsWith('/auth/v1/signup')){const r=await P.query('insert into auth.users(email,pw) values($1,$2) returning *',[b.email,b.password]);return out(200,mk(r.rows[0]))}
if(u.includes('grant_type=password')){const r=await P.query('select * from auth.users where email=$1 and pw=$2',[b.email,b.password]);return r.rows[0]?out(200,mk(r.rows[0])):out(400,{msg:'bad login'})}
if(u.includes('refresh_token')){const x=R[b.refresh_token];return x?out(200,mk(x)):out(400,{msg:'bad refresh'})}
if(u.includes('logout'))return out(204);
const fn=u.split('/rpc/')[1];if(!/^[a-z_]+$/.test(fn))return out(404,{});const usr=T[(q.headers.authorization||'').slice(7)];const k=await P.connect();
try{await k.query('begin');await k.query('set local role '+(usr?'authenticated':'anon'));await k.query("select set_config('request.jwt.claim.sub',$1,true)",[usr?usr.id:'']);
const ks=Object.keys(b);const r=await k.query(`select public.${fn}(${ks.map((x,i)=>x+'=>$'+(i+1)).join(',')}) x`,ks.map(x=>b[x]));await k.query('commit');out(200,r.rows[0].x===''?null:r.rows[0].x)}
catch(e){await k.query('rollback');out(/^PT/.test(e.code)?+e.code.slice(2):e.code=='42501'?(usr?403:401):400,{code:e.code,message:e.message})}finally{k.release()}
}catch(e){out(500,{message:String(e)})}}).listen(8099,()=>console.log('shim up'))
