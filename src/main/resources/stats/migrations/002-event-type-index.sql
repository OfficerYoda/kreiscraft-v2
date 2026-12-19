-- Index type-filtered activity feed queries ordered by (at DESC, seq DESC).
CREATE INDEX IF NOT EXISTS event_type ON event (type, at DESC, seq DESC);
