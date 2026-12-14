-- Schema v1 of the stats database. Never edit an applied migration; add a new numbered file.
CREATE TABLE player (
  uuid            TEXT PRIMARY KEY,
  name            TEXT NOT NULL,
  first_joined_at INTEGER NOT NULL,
  last_seen_at    INTEGER,
  hidden          INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE stat (
  uuid  TEXT NOT NULL REFERENCES player(uuid),
  key   TEXT NOT NULL,
  value REAL NOT NULL,
  PRIMARY KEY (uuid, key)
);

CREATE TABLE distance_mode (
  uuid   TEXT NOT NULL REFERENCES player(uuid),
  mode   TEXT NOT NULL,
  blocks REAL NOT NULL,
  PRIMARY KEY (uuid, mode)
);

CREATE TABLE tally (
  uuid  TEXT NOT NULL REFERENCES player(uuid),
  list  TEXT NOT NULL,
  id    TEXT NOT NULL,
  name  TEXT NOT NULL,
  count INTEGER NOT NULL,
  PRIMARY KEY (uuid, list, id)
);

CREATE TABLE event (
  seq         INTEGER PRIMARY KEY AUTOINCREMENT,
  type        TEXT NOT NULL,
  at          INTEGER NOT NULL,
  player_uuid TEXT NOT NULL,
  victim_uuid TEXT,
  text        TEXT NOT NULL,
  data        TEXT NOT NULL
);
CREATE INDEX event_at ON event (at DESC, seq DESC);
CREATE INDEX event_subject ON event (player_uuid, at DESC, seq DESC);
CREATE INDEX event_victim ON event (victim_uuid, at DESC, seq DESC);
