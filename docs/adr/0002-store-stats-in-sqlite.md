# Store the statistics feature in SQLite

The statistics feature keeps its Activity Data in a SQLite database, `stats.db` in the plugin data
folder, instead of a `DataFile<T>` YAML file under `data/`. It holds per-player totals and tallies,
the Activity Event feed and the hidden flag, and serves `GET /stats/*`. This narrows ADR-5 and
ADR-10 in `docs/explanation/design-decisions.md`: they place Activity Data in YAML data files, which
suits small records that are loaded whole and flushed on a timer.

Statistics do not fit that shape. The roster is large and every player is rewritten by each sweep,
the Activity Event feed is append-only and never trimmed, and it is read in keyset pages while new
events arrive. A single in-memory YAML document would rewrite everything on each auto-save, keep the
whole feed on the heap, and offer no transactions, so a crash mid-save could lose or tear data.
SQLite gives atomic multi-row writes, indexed paging and a schema version (`PRAGMA user_version`)
with migrations, through the `org.sqlite.JDBC` driver Paper already bundles, so nothing is shaded.

The file stays outside `data/` and is not registered with `ConfigService`: `AutoSaveTask` does not
flush it, `/kreiscraft reload` does not touch it, and `StatsStore` is the only code that opens it,
from one writer thread. Other modules keep using `DataFile<T>` (see
`docs/how-to/persist-module-state.md`); reach for SQLite only for data that is large, append-only or
queried by key. The cost is a second persistence mechanism with its own backups
(`stats.db.v<old>.bak`, `stats-backup-*.db`) and a file that is not hand-editable like YAML.

The database runs in WAL mode (`PRAGMA journal_mode = WAL`, set once the migrations have run), so
`stats.db-wal` and `stats.db-shm` live next to `stats.db` while the plugin is up. Writes still go
through one connection on the single writer thread, but `GET /stats/events` reads through a second,
read-only connection that `StatsStore` opens after the migrations, so a page of events never waits
for a snapshot rebuild or a sweep write. If the file system cannot do WAL, there is no second
connection and reads share the writer's. A file whose `user_version` is newer than the plugin is
refused by reading its header directly, without opening it in SQLite, so such a file and its
directory stay untouched. The pre-migration backup is made with `VACUUM INTO`, not a file copy, so
it is consistent while changes still sit in the WAL.

The snapshot that serves `GET /stats/players` and `/stats/overview` is not rebuilt on every write:
writes mark it stale and one rebuild runs about two seconds after the first of a burst. The cost is
that those endpoints can lag a write by about two seconds, which is inside their `Cache-Control`.
