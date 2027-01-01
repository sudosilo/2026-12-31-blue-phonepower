// Phone Power server. Accounts, device check in, and the live fleet count.
// No outside packages. Data is one JSON file on the Railway volume.
'use strict';
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const PORT = process.env.PORT || 8080;
const DATA_DIR = process.env.RAILWAY_VOLUME_MOUNT_PATH || process.env.DATA_DIR || path.join(__dirname, 'data');
const DATA_FILE = path.join(DATA_DIR, 'phonepower-data.json');
const ONLINE_MS = 15000;
const CODE_MS = 10 * 60 * 1000;
const SESSION_MS = 60 * 24 * 3600 * 1000;
const MAX_DEVICES = 200;
const MAX_USERS = 5000;
const MAX_SPEED = 1e11;

fs.mkdirSync(DATA_DIR, { recursive: true });
let db = { users: {}, sessions: {}, devices: {} };
if (fs.existsSync(DATA_FILE)) db = JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'));
for (const k of ['users', 'sessions', 'devices']) db[k] = Object.assign(Object.create(null), db[k]);

const codes = new Map();   // join code -> { user, exp }
const live = new Map();    // device id -> last check in, kept in memory
const hits = new Map();    // rate limit buckets

let dirty = false;
function save() { dirty = true; }
function flush() {
  if (!dirty) return;
  const tmp = DATA_FILE + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(db));
  fs.renameSync(tmp, DATA_FILE);
  dirty = false;
}
setInterval(() => { try { flush(); } catch (e) { console.error('save failed', e.message); } }, 1000).unref();
setInterval(() => {
  const now = Date.now();
  for (const [k, v] of codes) if (v.exp < now) codes.delete(k);
  for (const [k, v] of hits) if (v.reset < now) hits.delete(k);
  for (const k in db.sessions) if (db.sessions[k].exp < now) { delete db.sessions[k]; save(); }
}, 60000).unref();
for (const s of ['SIGTERM', 'SIGINT']) process.on(s, () => { try { flush(); } finally { process.exit(0); } });

const sha = s => crypto.createHash('sha256').update(s).digest('hex');
const token = () => crypto.randomBytes(32).toString('base64url');
const scrypt = (pass, salt) => new Promise((ok, no) =>
  crypto.scrypt(pass, salt, 32, (e, k) => e ? no(e) : ok(k)));

class Oops extends Error { constructor(status, msg) { super(msg); this.status = status; } }

function limit(key, max, ms) {
  const now = Date.now();
  let h = hits.get(key);
  if (!h || h.reset < now) hits.set(key, h = { n: 0, reset: now + ms });
  if (++h.n > max) throw new Oops(429, 'Too many tries. Wait a few minutes.');
}
function clean(s, max) {
  return String(s == null ? '' : s).replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, max);
}
function num(v, max) { v = Number(v); return Number.isFinite(v) && v >= 0 ? Math.min(v, max) : 0; }

function bearer(req) {
  const m = /^Bearer (.+)$/.exec(req.headers.authorization || '');
  return m ? sha(m[1]) : '';
}
function needUser(req) {
  const s = db.sessions[bearer(req)];
  if (!s || s.exp < Date.now()) throw new Oops(401, 'Sign in again.');
  return s.user;
}
function needDevice(req) {
  const h = bearer(req);
  const id = h && Object.keys(db.devices).find(k => db.devices[k].hash === h);
  if (!id) throw new Oops(401, 'This phone was removed from the fleet.');
  return id;
}
function startSession(user) {
  const t = token();
  db.sessions[sha(t)] = { user, exp: Date.now() + SESSION_MS };
  save();
  return { token: t, name: db.users[user].name };
}
function addDevice(user, name) {
  const mine = Object.values(db.devices).filter(d => d.user === user);
  if (mine.length >= MAX_DEVICES) throw new Oops(400, 'This fleet is full.');
  const t = token(), id = crypto.randomBytes(8).toString('hex');
  db.devices[id] = { user, hash: sha(t), name: clean(name, 24) || 'Phone', speed: 0, cores: 0, measured: 0, ask: 0, added: Date.now() };
  save();
  return { token: t, id };
}
function ownDevice(user, id) {
  const d = db.devices[id];
  if (!d || d.user !== user) throw new Oops(404, 'That phone is not in this fleet.');
  return d;
}

const routes = {
  'GET /': async () => ({ ok: true, app: 'phonepower' }),

  'POST /api/signup': async (req, b, ip) => {
    limit('up:' + ip, 10, 3600000);
    const name = clean(b.name, 24), id = name.toLowerCase(), pass = String(b.pass || '');
    if (!/^[a-z0-9_.-]{3,24}$/.test(id)) throw new Oops(400, 'Pick a name with at least three letters or numbers and no spaces.');
    if (pass.length < 8 || pass.length > 200) throw new Oops(400, 'The password needs at least eight characters.');
    if (Object.keys(db.users).length >= MAX_USERS) throw new Oops(400, 'Sign up is full.');
    const salt = crypto.randomBytes(16).toString('hex');
    const key = (await scrypt(pass, salt)).toString('hex');
    if (db.users[id]) throw new Oops(409, 'That name is taken.');
    db.users[id] = { name, salt, key };
    return startSession(id);
  },
  'POST /api/signin': async (req, b, ip) => {
    const id = clean(b.name, 24).toLowerCase();
    limit('in:' + ip, 30, 600000);
    limit('in:' + ip + ':' + id, 8, 600000);
    const u = db.users[id];
    const key = await scrypt(String(b.pass || '').slice(0, 200), u ? u.salt : 'none');
    if (!u || !crypto.timingSafeEqual(key, Buffer.from(u.key, 'hex'))) throw new Oops(401, 'That name and password do not match.');
    return startSession(id);
  },
  'POST /api/signout': async req => { delete db.sessions[bearer(req)]; save(); return {}; },

  'POST /api/code': async req => {
    const user = needUser(req);
    limit('code:' + user, 60, 600000);
    for (const [k, v] of codes) if (v.user === user) codes.delete(k);
    const abc = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
    let c;
    do { c = Array.from({ length: 8 }, () => abc[crypto.randomInt(abc.length)]).join(''); } while (codes.has(c));
    codes.set(c, { user, exp: Date.now() + CODE_MS });
    return { code: c, exp: CODE_MS };
  },
  'POST /api/join': async (req, b, ip) => {
    limit('join:' + ip, 40, 600000);
    const c = codes.get(clean(b.code, 12).toUpperCase().replace(/[^A-Z0-9]/g, ''));
    if (!c || c.exp < Date.now()) throw new Oops(400, 'That code is wrong or ran out. Make a new one.');
    return Object.assign(addDevice(c.user, b.name), { fleet: db.users[c.user].name });
  },
  'POST /api/join-self': async (req, b) => {
    const user = needUser(req);
    return Object.assign(addDevice(user, b.name), { fleet: db.users[user].name });
  },

  'POST /api/beat': async (req, b) => {
    const id = needDevice(req), d = db.devices[id];
    live.set(id, {
      at: Date.now(),
      busy: !!b.busy,
      battery: b.battery == null ? null : num(b.battery, 100),
      charging: b.charging == null ? null : !!b.charging
    });
    if (b.speed != null && num(b.speed, MAX_SPEED) > 0) {
      d.speed = num(b.speed, MAX_SPEED); d.cores = num(b.cores, 256); d.measured = Date.now(); save();
    }
    return { ask: d.ask, name: d.name };
  },
  'POST /api/pause': async req => { live.delete(needDevice(req)); return {}; },
  'POST /api/leave': async req => {
    const id = needDevice(req); delete db.devices[id]; live.delete(id); save(); return {};
  },

  'GET /api/fleet': async req => {
    const user = needUser(req), now = Date.now();
    const devices = Object.keys(db.devices).filter(id => db.devices[id].user === user).map(id => {
      const d = db.devices[id], l = live.get(id), on = !!l && now - l.at < ONLINE_MS;
      return { id, name: d.name, speed: d.speed, cores: d.cores, measured: d.measured, added: d.added,
        online: on, busy: on && l.busy, battery: on ? l.battery : null, charging: on ? l.charging : null };
    }).sort((a, b) => a.added - b.added);
    const on = devices.filter(d => d.online);
    return { name: db.users[user].name, devices, online: on.length, total: devices.length,
      power: on.reduce((n, d) => n + d.speed, 0), known: devices.reduce((n, d) => n + d.speed, 0) };
  },
  'POST /api/measure': async req => {
    const user = needUser(req), now = Date.now();
    for (const d of Object.values(db.devices)) if (d.user === user) d.ask = now;
    save(); return {};
  },
  'POST /api/rename': async (req, b) => {
    const d = ownDevice(needUser(req), String(b.id)); d.name = clean(b.name, 24) || d.name; save(); return {};
  },
  'POST /api/remove': async (req, b) => {
    const id = String(b.id); ownDevice(needUser(req), id);
    delete db.devices[id]; live.delete(id); save(); return {};
  }
};

function readBody(req) {
  return new Promise((ok, no) => {
    let s = '', size = 0;
    req.on('data', c => {
      size += c.length;
      if (size > 8192) { no(new Oops(413, 'Too big.')); req.destroy(); } else s += c;
    });
    req.on('end', () => {
      if (!s) return ok({});
      try { const v = JSON.parse(s); ok(v && typeof v === 'object' ? v : {}); } catch (e) { no(new Oops(400, 'Bad request.')); }
    });
    req.on('error', no);
  });
}

http.createServer(async (req, res) => {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Headers', 'authorization, content-type');
  res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
  res.setHeader('Access-Control-Max-Age', '86400');
  res.setHeader('Cache-Control', 'no-store');
  if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
  let status = 200, out;
  try {
    const key = req.method + ' ' + req.url.split('?')[0];
    const go = Object.hasOwn(routes, key) ? routes[key] : null;
    if (!go) throw new Oops(404, 'Nothing here.');
    // Railway sets x-real-ip at its edge, so callers cannot fake it there.
    const ip = req.headers['x-real-ip'] || req.socket.remoteAddress;
    out = await go(req, req.method === 'POST' ? await readBody(req) : {}, ip);
  } catch (e) {
    status = e.status || 500;
    if (!e.status) console.error(e);
    out = { error: e.status ? e.message : 'The server tripped. Try again.' };
  }
  if (res.destroyed) return;
  res.writeHead(status, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(out));
}).listen(PORT, () => console.log('phonepower listening on', PORT, 'data in', DATA_DIR));
