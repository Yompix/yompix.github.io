// Ignyx Cloud: shared game settings for Ignyx Play, Mali GPUs only.
// Cloudflare Worker + D1, free tier. No Steam data, no personal data:
// an author is a salted hash of the yompix account id, a device is model + GPU + SoC + Android version.
// Settings are data only: every key and value is checked against a fixed allowlist (see cleanConfig),
// so a shared setting can't carry scripts, file paths or library loads.

const YOMPIX_API = 'https://office-dreams-production.up.railway.app/api/site/';
const SITE_ORIGIN = 'https://yompix.github.io';

const MAX_BODY = 32 * 1024;
const MAX_CONFIG_JSON = 8 * 1024;
const MAX_NOTES = 200;
const MAX_TAGS = 8;
const HIDE_AFTER_REPORTS = 3;

// Limits per hour unless noted. Keep well inside the D1 free tier (100k writes/day).
const LIMITS = {
  readIp: [600, 600],          // 600 reads / 10 min per IP
  writeIp: [30, 3600],         // 30 writes / hour per IP
  runAuthor: [20, 86400],      // 20 shared settings / day per account
  reportAuthor: [30, 86400],   // 30 reports / day per account
  authIp: [20, 3600],          // 20 account checks / hour per IP
  writesDay: [20000, 86400],   // whole service
};

const ALLOWED_TAGS = new Set([
  'smooth', 'playable', 'stutter', 'crash', 'audio_issue', 'graphics_issue', 'controls_issue', 'slow_start',
  'works_offline', 'battery_saver',
]);

export default {
  async fetch(request, env, ctx) {
    try {
      return await route(request, env, ctx);
    } catch (e) {
      return json({ error: 'server' }, 500);
    }
  },
  // Daily clean-up so the limit and login tables don't grow forever.
  async scheduled(event, env) {
    const now = Date.now();
    await env.DB.prepare('DELETE FROM limits WHERE reset_at < ?1').bind(now - 86400000).run();
    await env.DB.prepare('DELETE FROM auth_cache WHERE exp < ?1').bind(now).run();
  },
};

// Read limits are kept in this Worker's memory (approximate, but costs no database writes).
const memHits = new Map();
function memHit(key, [max, windowSec]) {
  const now = Date.now();
  let e = memHits.get(key);
  if (!e || e.reset <= now) {
    e = { n: 0, reset: now + windowSec * 1000 };
    memHits.set(key, e);
    if (memHits.size > 5000) for (const [k, v] of memHits) if (v.reset <= now) memHits.delete(k);
  }
  e.n++;
  return e.n <= max;
}

async function route(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, '') || '/';
  const method = request.method;

  if (method === 'OPTIONS') return cors(new Response(null, { status: 204 }), request);
  if (path === '/health') return json({ ok: true, service: 'ignyx-cloud' });

  const ipKey = await sha(String(request.headers.get('cf-connecting-ip') || 'none'), 16);

  if (method === 'GET') {
    if (!memHit('r:' + ipKey, LIMITS.readIp)) return limited();
    let res;
    if (path === '/api/games/search') res = await searchGames(env, url);
    else if (path === '/api/devices') res = await searchDevices(env, url);
    else if (path === '/api/compatibility') res = await compatibility(env, url);
    else if (path === '/api/crash-help') res = await crashHelp(env, url);
    else res = json({ error: 'not_found' }, 404);
    return cors(res, request);
  }

  if (method === 'POST') {
    if (path === '/api/best-config') {
      // A lookup, not a write: limited like reads.
      if (!memHit('r:' + ipKey, LIMITS.readIp)) return limited();
      const body = await readBody(request);
      if (body === null) return json({ error: 'bad_body' }, 400);
      return bestConfig(env, body);
    }
    const m = path.match(/^\/api\/runs\/(\d{1,12})\/report$/);
    if (path !== '/api/game-run' && !m) return json({ error: 'not_found' }, 404);
    if (!(await hit(env, 'w:' + ipKey, LIMITS.writeIp))) return limited();
    if (!(await hit(env, 'wd', LIMITS.writesDay))) return limited();
    if (m) return report(env, request, Number(m[1]), ipKey);
    const body = await readBody(request);
    if (body === null) return json({ error: 'bad_body' }, 400);
    return gameRun(env, request, body, ipKey);
  }
  return json({ error: 'method' }, 405);
}

// ---------- reads ----------

async function searchGames(env, url) {
  const q = norm(url.searchParams.get('q') || '').slice(0, 80);
  if (!q) return json({ games: [] });
  const rows = await env.DB.prepare(
    'SELECT id, name FROM games WHERE norm LIKE ?1 ESCAPE \'\\\' ORDER BY (norm = ?2) DESC, length(norm) LIMIT 20',
  ).bind('%' + likeEscape(q) + '%', q).all();
  return json({ games: rows.results || [] });
}

async function searchDevices(env, url) {
  const model = normModel(url.searchParams.get('model') || '').slice(0, 80);
  if (!model) return json({ devices: [] });
  const rows = await env.DB.prepare(
    'SELECT id, model, gpu, android AS androidVer, soc FROM devices WHERE model_norm = ?1 ORDER BY id DESC LIMIT 20',
  ).bind(model).all();
  return json({ devices: rows.results || [] });
}

async function compatibility(env, url) {
  const gameId = int(url.searchParams.get('gameId'), 0);
  if (gameId <= 0) return json({ runs: [], total: 0, page: 0, pageSize: 20 });
  const page = clamp(int(url.searchParams.get('page'), 0), 0, 500);
  const limit = clamp(int(url.searchParams.get('limit'), 20), 1, 200);
  const sort = url.searchParams.get('sort') === 'created_at' ? 'r.created_at DESC' : 'r.rating DESC, IFNULL(r.avg_fps, 0) DESC, r.updated_at DESC';
  const where = ['r.game_id = ?1', 'r.hidden = 0'];
  const args = [gameId];
  const deviceId = int(url.searchParams.get('deviceId'), 0);
  const gpu = url.searchParams.get('gpu') || '';
  if (deviceId > 0) {
    where.push('r.device_id = ?' + (args.length + 1));
    args.push(deviceId);
  } else if (gpu) {
    const key = gpuKey(gpu);
    if (key) {
      where.push('r.gpu_key = ?' + (args.length + 1));
      args.push(key);
    } else if (/^family:arm:g\d_{0,3}$/.test(gpu)) {
      where.push('r.gpu_key LIKE ?' + (args.length + 1));
      args.push(gpu.slice(7));
    }
  }
  const w = where.join(' AND ');
  const total = await env.DB.prepare('SELECT COUNT(*) AS n FROM runs r WHERE ' + w).bind(...args).first();
  const rows = await env.DB.prepare(
    'SELECT r.*, d.model, d.gpu, d.android, d.soc FROM runs r JOIN devices d ON d.id = r.device_id WHERE ' + w +
      ' ORDER BY ' + sort + ' LIMIT ' + limit + ' OFFSET ' + page * limit,
  ).bind(...args).all();
  return json({ runs: (rows.results || []).map(runOut), total: (total && total.n) || 0, page, pageSize: limit });
}

async function crashHelp(env, url) {
  const sig = String(url.searchParams.get('sig') || '');
  let gameId = int(url.searchParams.get('gameId'), 0);
  if (gameId <= 0) {
    const gameNorm = norm(String(url.searchParams.get('gameName') || '').slice(0, 200));
    if (gameNorm) {
      const g = await env.DB.prepare('SELECT id FROM games WHERE norm = ?1').bind(gameNorm).first();
      if (g) gameId = g.id;
    }
  }
  const key = gpuKey(url.searchParams.get('gpu') || '');
  if (!/^[a-z0-9_]{3,40}$/.test(sig) || gameId <= 0 || !key) return json({ runs: [] });
  const rows = await env.DB.prepare(
    'SELECT r.*, d.model, d.gpu, d.android, d.soc, COUNT(DISTINCT c.author) AS helped FROM crash_fixes c ' +
      'JOIN runs r ON r.id = c.run_id JOIN devices d ON d.id = r.device_id ' +
      'WHERE c.sig = ?1 AND c.game_id = ?2 AND c.gpu_key LIKE ?3 AND r.hidden = 0 ' +
      // Two different accounts must have had it help before it is offered to others.
      'GROUP BY r.id HAVING helped >= 2 ORDER BY (r.gpu_key = ?4) DESC, helped DESC, r.rating DESC LIMIT 3',
  ).bind(sig, gameId, familyLike(key), key).all();
  return json({ runs: (rows.results || []).map((r) => Object.assign(runOut(r), { helped: r.helped })) });
}

async function bestConfig(env, body) {
  const none = json({ bestConfig: {}, matchType: 'no_match', matchedGpu: null, matchedDeviceId: null, matchedStore: null });
  const game = await env.DB.prepare('SELECT id FROM games WHERE norm = ?1').bind(norm(str(body.gameName, 200))).first();
  const key = gpuKey(str(body.gpuName, 200));
  if (!game || !key) return none;
  const store = storeName(str(body.game_store, 40));
  // One row per distinct config; a config shared by more accounts with good marks ranks higher.
  const pick = async (cond, val) => env.DB.prepare(
    'SELECT r.configs, r.gpu_key, r.device_id, r.store, d.gpu, COUNT(DISTINCT r.author) AS votes, AVG(r.rating) AS avg_rating, ' +
      'MAX(IFNULL(r.avg_fps, 0)) AS fps FROM runs r JOIN devices d ON d.id = r.device_id ' +
      'WHERE r.game_id = ?1 AND r.hidden = 0 AND r.rating >= 4 AND ' + cond +
      ' GROUP BY r.config_hash ORDER BY (votes * 2 + avg_rating * 3 + MIN(fps, 60) / 15) DESC LIMIT 1',
  ).bind(game.id, val).first();
  let row = await pick('r.gpu_key = ?2', key);
  let matchType = 'exact_gpu_match';
  if (!row && /^arm:g\d/.test(key)) {
    row = await pick('r.gpu_key LIKE ?2', familyLike(key));
    matchType = 'gpu_family_match';
  }
  if (!row) return none;
  const cfg = cleanConfig(safeParse(row.configs));
  if (!cfg) return none;
  return json({ bestConfig: cfg, matchType, matchedGpu: row.gpu, matchedDeviceId: row.device_id, matchedStore: row.store || store });
}

// ---------- writes (need a yompix account) ----------

async function gameRun(env, request, body, ipKey) {
  const author = await authorOf(env, request, ipKey);
  if (author.error) return json({ error: author.error }, author.status);
  if (!(await hit(env, 'ra:' + author.id, LIMITS.runAuthor))) return limited();

  const gameName = str(body.gameName, 200).trim();
  const gameNorm = norm(gameName);
  if (!gameNorm) return json({ error: 'game' }, 400);
  const gpu = str(body.gpuName, 120).trim();
  const key = gpuKey(gpu);
  if (!key || !key.startsWith('arm:')) return json({ error: 'mali_only' }, 400);
  const model = str(body.deviceModel, 80).trim();
  if (!normModel(model)) return json({ error: 'device' }, 400);
  const rating = int(body.rating, 0);
  if (rating < 1 || rating > 5) return json({ error: 'rating' }, 400);
  const configs = cleanConfig(typeof body.configs === 'object' ? body.configs : safeParse(body.configs));
  if (!configs) return json({ error: 'config' }, 400);
  const configsText = JSON.stringify(configs);
  if (configsText.length > MAX_CONFIG_JSON) return json({ error: 'config_size' }, 400);
  const tags = (Array.isArray(body.tags) ? body.tags : []).map((t) => String(t)).filter((t) => ALLOWED_TAGS.has(t)).slice(0, MAX_TAGS);
  const notes = cleanNotes(body.notes);
  const fps = num(body.avgFps, 0, 240);
  const session = body.sessionLengthSec == null ? null : clamp(int(body.sessionLengthSec, 0), 0, 7 * 86400);
  const now = Date.now();

  await env.DB.prepare('INSERT OR IGNORE INTO games (name, norm, created_at) VALUES (?1, ?2, ?3)').bind(gameName.slice(0, 120), gameNorm, now).run();
  const game = await env.DB.prepare('SELECT id FROM games WHERE norm = ?1').bind(gameNorm).first();
  const android = str(body.androidVersion, 16).replace(/[^0-9.]/g, '');
  await env.DB.prepare(
    'INSERT OR IGNORE INTO devices (model, model_norm, manufacturer, gpu, gpu_key, soc, android) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)',
  ).bind(model, normModel(model), str(body.deviceManufacturer, 40).trim(), gpu, key, str(body.socName, 60).trim(), android).run();
  const dev = await env.DB.prepare('SELECT id FROM devices WHERE model_norm = ?1 AND gpu_key = ?2 AND android = ?3')
    .bind(normModel(model), key, android).first();
  const hash = await sha(configsText, 24);
  // One entry per account per game per device: sharing again replaces the old one.
  await env.DB.prepare(
    'INSERT INTO runs (game_id, device_id, gpu_key, author, rating, tags, notes, configs, config_hash, avg_fps, session_sec, store, app_version, created_at, updated_at) ' +
      'VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?14) ' +
      'ON CONFLICT (author, game_id, device_id) DO UPDATE SET rating = ?5, tags = ?6, notes = ?7, configs = ?8, config_hash = ?9, ' +
      'avg_fps = ?10, session_sec = ?11, store = ?12, app_version = ?13, updated_at = ?14, gpu_key = ?3',
  ).bind(game.id, dev.id, key, author.id, rating, JSON.stringify(tags), notes, configsText, hash, fps, session,
    storeName(str(body.gameStore || body.game_store, 40)), str(body.appVersion, 20), now).run();
  const run = await env.DB.prepare('SELECT id FROM runs WHERE author = ?1 AND game_id = ?2 AND device_id = ?3')
    .bind(author.id, game.id, dev.id).first();
  // "This setting fixed my crash": remembered only with a good mark.
  const sig = String(body.fixedCrashSig || '');
  if (rating >= 3 && /^[a-z0-9_]{3,40}$/.test(sig)) {
    await env.DB.prepare('INSERT OR IGNORE INTO crash_fixes (sig, game_id, gpu_key, run_id, author, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)')
      .bind(sig, game.id, key, run.id, author.id, now).run();
  }
  return json({ id: run.id, created: true });
}

async function report(env, request, runId, ipKey) {
  const author = await authorOf(env, request, ipKey);
  if (author.error) return json({ error: author.error }, author.status);
  if (!(await hit(env, 'rp:' + author.id, LIMITS.reportAuthor))) return limited();
  const run = await env.DB.prepare('SELECT id, author FROM runs WHERE id = ?1').bind(runId).first();
  if (!run) return json({ error: 'not_found' }, 404);
  if (run.author === author.id) return json({ ok: true });
  const ins = await env.DB.prepare('INSERT OR IGNORE INTO reports (run_id, author, created_at) VALUES (?1, ?2, ?3)').bind(runId, author.id, Date.now()).run();
  if (ins.meta && ins.meta.changes) {
    await env.DB.prepare('UPDATE runs SET reports = reports + 1, hidden = CASE WHEN reports + 1 >= ?2 THEN 1 ELSE hidden END WHERE id = ?1')
      .bind(runId, HIDE_AFTER_REPORTS).run();
  }
  return json({ ok: true });
}

// Account check: the app sends the yompix account token; the yompix server says if it is valid.
// Only a salted hash of the account id is kept, and the token itself is never stored.
async function authorOf(env, request, ipKey) {
  const h = request.headers.get('authorization') || '';
  const m = h.match(/^Bearer ([A-Za-z0-9_-]{12})\.([A-Za-z0-9_-]{8,200})$/);
  if (!m) return { error: 'login', status: 401 };
  const salt = env.AUTHOR_SALT || 'ignyx-cloud-v1';
  const tokenHash = await sha(salt + '|' + h, 32);
  const now = Date.now();
  const cached = await env.DB.prepare('SELECT author FROM auth_cache WHERE h = ?1 AND exp > ?2').bind(tokenHash, now).first();
  if (cached) return { id: cached.author };
  if (!(await hit(env, 'au:' + ipKey, LIMITS.authIp))) return { error: 'slow', status: 429 };
  let ok = false;
  try {
    const r = await fetch((env.YOMPIX_API || YOMPIX_API) + 'me', { headers: { authorization: h }, signal: AbortSignal.timeout(6000) });
    if (r.status === 401 || r.status === 403) return { error: 'login', status: 401 };
    const j = await r.json().catch(() => null);
    ok = r.ok && j && j.ok === true;
  } catch (e) {
    return { error: 'account_server', status: 503 };
  }
  if (!ok) return { error: 'login', status: 401 };
  const id = await sha(salt + '|acct|' + m[1], 32);
  await env.DB.prepare('INSERT OR REPLACE INTO auth_cache (h, author, exp) VALUES (?1, ?2, ?3)').bind(tokenHash, id, now + 30 * 60 * 1000).run();
  return { id };
}

// ---------- config allowlist ----------

const SAFE = /^[A-Za-z0-9 ._,=:;+|\-]*$/;
const WORD = /^[A-Za-z0-9._\-]*$/;
const BOOL = /^(true|false|0|1)$/;
const FIELDS = {
  graphicsDriver: [64, WORD],
  graphicsDriverVersion: [64, WORD],
  graphicsDriverConfig: [4096, SAFE],
  dxwrapper: [32, WORD],
  dxwrapperConfig: [1024, SAFE],
  startupSelection: [4, /^\d*$/],
  box64Version: [64, WORD],
  box64Preset: [64, WORD],
  containerVariant: [8, /^(bionic|glibc)$/i],
  wineVersion: [64, WORD],
  emulator: [32, WORD],
  fexcoreVersion: [64, WORD],
  fexcoreTSOMode: [32, WORD],
  fexcoreX87Mode: [32, WORD],
  fexcoreMultiBlock: [32, WORD],
  fexcorePreset: [64, WORD],
  useLegacyDRM: [5, BOOL],
  launchRealSteam: [5, BOOL],
  launchBionicSteam: [5, BOOL],
  steamOfflineMode: [5, BOOL],
  suspendPolicy: [32, WORD],
  cpuList: [64, /^[0-9,]*$/],
  cpuListWoW64: [64, /^[0-9,]*$/],
  audioDriver: [32, WORD],
  wincomponents: [1024, /^[A-Za-z0-9_=,.\-]*$/],
  videoMemorySize: [6, /^\d*$/],
  screenSize: [9, /^(\d{3,4}x\d{3,4})?$/],
  execArgs: [128, /^([+\-][A-Za-z0-9_.=+\-]*( [+\-][A-Za-z0-9_.=+\-]*)*)?$/],
  envVars: [2048, null],
};

const ENV_PREFIXES = ['DXVK_', 'VKD3D_', 'BOX64_', 'FEX_', 'MESA_', 'ZINK_', 'GALLIUM_'];
const ENV_EXACT = new Set(['WINEESYNC', 'WINEFSYNC', 'WINEDLLOVERRIDES', 'WINEDEBUG', 'WINE_DISABLE_FULLSCREEN_HACK']);
const ENV_BANNED = /(_PATH|_FILE|_DIR|_DIRS|_LIB|_LIBRARY|_LOG|_CONFIG_FILE|_ICD|_LAYER|_LAYERS|_TRACE|_DUMP)$|LD_|PRELOAD|_BASH$|_EXEC|_SHADER_CACHE|_ENV\d*$|_ARGS$|LIBS$|RCFILE|ROOTFS|THUNK|_LOCATION$|_OVERRIDE$/;
const ENV_BAD_VALUE = /LD_|PRELOAD|ICD/i;

function cleanEnv(value) {
  if (typeof value !== 'string' || value.length > 2048 || /[\u0000\r\n]/.test(value)) return '';
  const out = [];
  for (const part of value.split(/\s+/)) {
    if (!part) continue;
    const i = part.indexOf('=');
    if (i <= 0) continue;
    const name = part.slice(0, i);
    const val = part.slice(i + 1);
    if (!/^[A-Z][A-Z0-9_]{1,63}$/.test(name)) continue;
    if (!(ENV_EXACT.has(name) || ENV_PREFIXES.some((p) => name.startsWith(p)))) continue;
    if (ENV_BANNED.test(name)) continue;
    const re = name === 'WINEDLLOVERRIDES' ? /^[A-Za-z0-9_,=;.*\-]{0,256}$/ : /^[A-Za-z0-9_.,=:+\-]{0,256}$/;
    if (!re.test(val)) continue;
    if (ENV_BAD_VALUE.test(val)) continue;
    out.push(name + '=' + val);
    if (out.length >= 32) break;
  }
  return out.join(' ');
}

function cleanConfig(cfg) {
  if (!cfg || typeof cfg !== 'object' || Array.isArray(cfg)) return null;
  const out = {};
  for (const [k, rule] of Object.entries(FIELDS)) {
    if (!(k in cfg)) continue;
    let v = cfg[k];
    if (typeof v === 'boolean' || typeof v === 'number') v = String(v);
    if (typeof v !== 'string') continue;
    v = v.trim();
    if (v.length > rule[0]) continue;
    if (k === 'envVars') {
      const e = cleanEnv(v);
      if (e) out[k] = e;
      continue;
    }
    if (!rule[1].test(v)) continue;
    if (rule[1] === BOOL) v = v === '1' || v === 'true' ? 'true' : 'false';
    out[k] = v;
  }
  // The same minimum the app needs to start a game.
  const variant = String(out.containerVariant || '').toLowerCase();
  if (variant !== 'bionic' && variant !== 'glibc') return null;
  if (variant === 'bionic' && !out.wineVersion) return null;
  if (!out.dxwrapper || !out.dxwrapperConfig) return null;
  return out;
}

// ---------- helpers ----------

function runOut(r) {
  return {
    id: r.id,
    rating: r.rating,
    avgFps: r.avg_fps,
    tags: safeParse(r.tags) || [],
    notes: r.notes || '',
    configs: cleanConfig(safeParse(r.configs)) || {},
    createdAt: new Date(r.updated_at || r.created_at).toISOString(),
    appVersion: r.app_version || '',
    sessionLengthSec: r.session_sec,
    gameStore: r.store || '',
    device: { id: r.device_id, model: r.model, gpu: r.gpu, androidVer: r.android, soc: r.soc },
  };
}

function cleanNotes(v) {
  if (typeof v !== 'string') return '';
  return v
    .replace(/[\u0000-\u001f\u007f\u200b-\u200f\u202a-\u202e]/g, ' ')
    .replace(/\b(?:https?:\/\/|www\.)\S+/gi, '')
    .replace(/\b[\w.-]+\.(?:com|ru|net|org|io|me|ua|gg|xyz|app|link|site)\b\S*/gi, '')
    .replace(/[<>]/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, MAX_NOTES);
}

// Same idea as the app: "Mali-G720 MC7" -> "arm:g720", "Immortalis-G925" -> "arm:g925".
function gpuKey(v) {
  const s = String(v || '').toLowerCase().replace(/\(tm\)/g, ' ').replace(/\s+/g, ' ').trim();
  if (!s || s.includes('unknown')) return '';
  const m = s.match(/\b(mali|immortalis)[ -]*([a-z]\d+)\b/);
  if (m) return 'arm:' + m[2];
  if (/^arm:[a-z]\d+$/.test(s)) return s;
  return '';
}

// "arm:g720" -> "arm:g7__": same generation and same number length (G720 / G715 / G710, not G71 or G76).
function familyLike(key) {
  return key.slice(0, 6) + '_'.repeat(Math.max(0, key.length - 6));
}

function storeName(v) {
  const n = String(v || '').toLowerCase().replace(/[^a-z0-9]+/g, '');
  return { steam: 'steam', epic: 'epic', epicgames: 'epic', gog: 'gog', gogcom: 'gog', amazon: 'amazon', custom: 'custom', customgame: 'custom' }[n] || '';
}

const norm = (v) => String(v || '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim().replace(/\s+/g, ' ');
const normModel = (v) => String(v || '').toLowerCase().replace(/[^a-z0-9]+/g, '');
const likeEscape = (v) => v.replace(/[\\%_]/g, (c) => '\\' + c);
const str = (v, max) => (typeof v === 'string' ? v : v == null ? '' : String(v)).slice(0, max);
const int = (v, d) => { const n = parseInt(v, 10); return Number.isFinite(n) ? n : d; };
const num = (v, lo, hi) => { const n = Number(v); return v == null || !Number.isFinite(n) ? null : Math.min(hi, Math.max(lo, n)); };
const clamp = (n, lo, hi) => Math.min(hi, Math.max(lo, n));
const safeParse = (v) => { if (typeof v !== 'string') return null; try { return JSON.parse(v); } catch (e) { return null; } };

async function readBody(request) {
  const len = Number(request.headers.get('content-length') || 0);
  if (len > MAX_BODY) return null;
  const text = await request.text();
  if (text.length > MAX_BODY) return null;
  const j = safeParse(text);
  return j && typeof j === 'object' && !Array.isArray(j) ? j : null;
}

async function sha(text, hexLen) {
  const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, '0')).join('').slice(0, hexLen);
}

async function hit(env, key, [max, windowSec]) {
  const now = Date.now();
  const row = await env.DB.prepare(
    'INSERT INTO limits (k, n, reset_at) VALUES (?1, 1, ?2) ON CONFLICT (k) DO UPDATE SET ' +
      'n = CASE WHEN reset_at <= ?3 THEN 1 ELSE n + 1 END, reset_at = CASE WHEN reset_at <= ?3 THEN ?2 ELSE reset_at END RETURNING n',
  ).bind(key, now + windowSec * 1000, now).first();
  return !row || row.n <= max;
}

function limited() {
  return json({ error: 'slow' }, 429, { 'retry-after': '60' });
}

function json(obj, status = 200, extra = {}) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: Object.assign({ 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' }, extra),
  });
}

function cors(res, request) {
  if (request.headers.get('origin') === SITE_ORIGIN) {
    res.headers.set('access-control-allow-origin', SITE_ORIGIN);
    res.headers.set('access-control-allow-methods', 'GET');
    res.headers.set('vary', 'origin');
  }
  return res;
}
