-- Ignyx Cloud (Cloudflare D1). Mali-only shared game settings.
CREATE TABLE IF NOT EXISTS games (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  norm TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS devices (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  model TEXT NOT NULL,
  model_norm TEXT NOT NULL,
  manufacturer TEXT NOT NULL DEFAULT '',
  gpu TEXT NOT NULL,
  gpu_key TEXT NOT NULL,
  soc TEXT NOT NULL DEFAULT '',
  android TEXT NOT NULL DEFAULT '',
  UNIQUE (model_norm, gpu_key, android)
);
CREATE INDEX IF NOT EXISTS devices_model ON devices (model_norm);
CREATE TABLE IF NOT EXISTS runs (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  game_id INTEGER NOT NULL,
  device_id INTEGER NOT NULL,
  gpu_key TEXT NOT NULL,
  author TEXT NOT NULL,
  rating INTEGER NOT NULL,
  tags TEXT NOT NULL DEFAULT '[]',
  notes TEXT NOT NULL DEFAULT '',
  configs TEXT NOT NULL,
  config_hash TEXT NOT NULL,
  avg_fps REAL,
  session_sec INTEGER,
  store TEXT NOT NULL DEFAULT '',
  app_version TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  hidden INTEGER NOT NULL DEFAULT 0,
  reports INTEGER NOT NULL DEFAULT 0,
  UNIQUE (author, game_id, device_id)
);
CREATE INDEX IF NOT EXISTS runs_game ON runs (game_id, hidden, gpu_key, rating);
CREATE INDEX IF NOT EXISTS runs_hash ON runs (game_id, config_hash);
CREATE TABLE IF NOT EXISTS reports (
  run_id INTEGER NOT NULL,
  author TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (run_id, author)
);
CREATE TABLE IF NOT EXISTS crash_fixes (
  sig TEXT NOT NULL,
  game_id INTEGER NOT NULL,
  gpu_key TEXT NOT NULL,
  run_id INTEGER NOT NULL,
  author TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (sig, game_id, run_id, author)
);
CREATE INDEX IF NOT EXISTS crash_fixes_sig ON crash_fixes (sig, game_id, gpu_key);
CREATE TABLE IF NOT EXISTS limits (
  k TEXT PRIMARY KEY,
  n INTEGER NOT NULL,
  reset_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS auth_cache (
  h TEXT PRIMARY KEY,
  author TEXT NOT NULL,
  exp INTEGER NOT NULL
);
