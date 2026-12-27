package io.github.namanwtf.engram.core.db

/**
 * The schema. Version 1 is the first release; later versions append to [MIGRATIONS] and never edit an earlier entry.
 * `PRAGMA user_version` holds the applied version.
 */
object Schema {
    const val VERSION = 17

    val MIGRATIONS: List<String> = listOf(
        """
        CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);

        -- The event log: one row per thing that entered the memory. Metadata only (no content), append-only except forget.
        CREATE TABLE events(
            seq INTEGER PRIMARY KEY AUTOINCREMENT,
            id TEXT NOT NULL UNIQUE,
            ts INTEGER NOT NULL,
            source TEXT NOT NULL,
            kind TEXT NOT NULL,
            sensitivity TEXT NOT NULL,
            consent TEXT NOT NULL,
            app TEXT,
            item_id TEXT
        );
        CREATE INDEX events_item ON events(item_id);
        CREATE TABLE forget_lock(id INTEGER PRIMARY KEY);
        CREATE TRIGGER events_no_update BEFORE UPDATE ON events BEGIN SELECT RAISE(ABORT, 'the event log is append-only'); END;
        CREATE TRIGGER events_no_delete BEFORE DELETE ON events WHEN NOT EXISTS (SELECT 1 FROM forget_lock)
            BEGIN SELECT RAISE(ABORT, 'the event log is append-only'); END;

        CREATE TABLE items(
            rid INTEGER PRIMARY KEY AUTOINCREMENT,
            id TEXT NOT NULL UNIQUE,
            kind TEXT NOT NULL,
            source TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            title TEXT NOT NULL DEFAULT '',
            text TEXT NOT NULL DEFAULT '',
            due_at INTEGER,
            sensitivity TEXT NOT NULL,
            direction TEXT NOT NULL DEFAULT 'self',
            sender TEXT,
            app TEXT,
            thread TEXT,
            event_id TEXT NOT NULL,
            state TEXT NOT NULL DEFAULT 'active'
        );
        CREATE INDEX items_created ON items(created_at DESC);
        CREATE INDEX items_source ON items(source);
        CREATE INDEX items_thread ON items(thread);

        CREATE TABLE attachments(
            id TEXT PRIMARY KEY,
            item_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            mime TEXT NOT NULL,
            size INTEGER NOT NULL,
            blob_name TEXT NOT NULL,
            wrapped_key BLOB NOT NULL,
            created_at INTEGER NOT NULL
        );
        CREATE INDEX attachments_item ON attachments(item_id);

        CREATE TABLE extractions(
            id TEXT PRIMARY KEY,
            item_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            value TEXT NOT NULL,
            span_start INTEGER NOT NULL,
            span_end INTEGER NOT NULL,
            confidence REAL NOT NULL,
            extractor TEXT NOT NULL,
            epoch_ms INTEGER,
            attrs TEXT NOT NULL DEFAULT '{}',
            user_state TEXT NOT NULL DEFAULT 'auto',
            created_at INTEGER NOT NULL
        );
        CREATE INDEX extractions_item ON extractions(item_id);
        CREATE INDEX extractions_kind ON extractions(kind);

        CREATE TABLE entities(
            id TEXT PRIMARY KEY,
            type TEXT NOT NULL,
            name TEXT NOT NULL,
            norm TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            user_state TEXT NOT NULL DEFAULT 'auto',
            UNIQUE(type, norm)
        );
        CREATE TABLE entity_aliases(
            entity_id TEXT NOT NULL,
            alias_norm TEXT NOT NULL,
            PRIMARY KEY(entity_id, alias_norm)
        );
        CREATE INDEX entity_aliases_norm ON entity_aliases(alias_norm);

        -- Graph edges with provenance (item_id, extraction_id, how) and confidence. user_state keeps a correction across re-extraction.
        CREATE TABLE links(
            id TEXT PRIMARY KEY,
            src_type TEXT NOT NULL,
            src_id TEXT NOT NULL,
            rel TEXT NOT NULL,
            dst_type TEXT NOT NULL,
            dst_id TEXT NOT NULL,
            confidence REAL NOT NULL,
            item_id TEXT,
            extraction_id TEXT,
            how TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            user_state TEXT NOT NULL DEFAULT 'auto',
            UNIQUE(src_type, src_id, rel, dst_type, dst_id)
        );
        CREATE INDEX links_dst ON links(dst_type, dst_id);
        CREATE INDEX links_item ON links(item_id);

        CREATE TABLE commitments(
            id TEXT PRIMARY KEY,
            item_id TEXT NOT NULL,
            extraction_id TEXT,
            direction TEXT NOT NULL,
            entity_id TEXT,
            what TEXT NOT NULL,
            due_at INTEGER,
            state TEXT NOT NULL DEFAULT 'open',
            confidence REAL NOT NULL,
            created_at INTEGER NOT NULL,
            user_state TEXT NOT NULL DEFAULT 'auto'
        );
        CREATE INDEX commitments_item ON commitments(item_id);

        CREATE TABLE embeddings(
            item_id TEXT PRIMARY KEY,
            model_id TEXT NOT NULL,
            dim INTEGER NOT NULL,
            vec BLOB NOT NULL
        );

        CREATE VIRTUAL TABLE items_fts USING fts5(
            title, text, extra,
            tokenize = "unicode61 remove_diacritics 2 categories 'L* N* Co M*'"
        );

        CREATE TABLE jobs(
            id TEXT PRIMARY KEY,
            item_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            state TEXT NOT NULL DEFAULT 'pending',
            attempts INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            last_error TEXT
        );
        CREATE INDEX jobs_item ON jobs(item_id);

        CREATE TABLE cards(
            id TEXT PRIMARY KEY,
            kind TEXT NOT NULL,
            dedupe_key TEXT NOT NULL UNIQUE,
            item_id TEXT NOT NULL,
            title TEXT NOT NULL,
            subtitle TEXT NOT NULL,
            reason TEXT NOT NULL,
            priority INTEGER NOT NULL,
            sensitivity TEXT NOT NULL,
            expires_at INTEGER,
            state TEXT NOT NULL DEFAULT 'open',
            created_at INTEGER NOT NULL,
            shown_at INTEGER,
            acted_at INTEGER,
            snooze_until INTEGER,
            actions TEXT NOT NULL
        );
        CREATE INDEX cards_item ON cards(item_id);
        CREATE INDEX cards_state ON cards(state);

        CREATE TABLE audit(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            ts INTEGER NOT NULL,
            actor TEXT NOT NULL,
            action TEXT NOT NULL,
            data_class TEXT NOT NULL,
            detail TEXT NOT NULL DEFAULT '',
            n INTEGER NOT NULL DEFAULT 0,
            allowed INTEGER NOT NULL DEFAULT 1
        );
        CREATE INDEX audit_ts ON audit(ts DESC);

        CREATE TABLE capture_consents(
            source TEXT PRIMARY KEY,
            enabled INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            detail TEXT NOT NULL DEFAULT ''
        );

        CREATE TABLE link_consents(
            package TEXT NOT NULL,
            cert_sha256 TEXT NOT NULL,
            data_class TEXT NOT NULL,
            granted_at INTEGER NOT NULL,
            revoked_at INTEGER,
            PRIMARY KEY(package, data_class)
        );

        CREATE TABLE pending_confirmations(
            id TEXT PRIMARY KEY,
            kind TEXT NOT NULL,
            payload TEXT NOT NULL,
            caller TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            state TEXT NOT NULL DEFAULT 'pending'
        );

        CREATE TABLE metrics(
            day TEXT NOT NULL,
            key TEXT NOT NULL,
            n INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(day, key)
        );
        """.trimIndent(),
        // 2: a stable key of an item in its source (a calendar instance), so a re-import updates the item instead of adding one, a
        // fingerprint of what the source said last time, so an unchanged re-import does nothing, the keys of items forgotten one by one, and
        // what a calendar's consent was given for
        """
        ALTER TABLE items ADD COLUMN source_key TEXT;
        ALTER TABLE items ADD COLUMN source_hash TEXT;
        CREATE UNIQUE INDEX items_source_key ON items(source, source_key) WHERE source_key IS NOT NULL;

        -- What a per-calendar consent was given for (account, account type, display name): a calendar id on the phone can be reused by
        -- another calendar after one is removed, and a consent must not carry over to it.
        ALTER TABLE capture_consents ADD COLUMN identity TEXT;

        -- Items the person forgot one by one from a source that sends them again (a calendar instance): the SHA-256 of their source
        -- key, so the next read does not bring them back. Removed when the whole source is forgotten.
        CREATE TABLE source_tombstones(
            source TEXT NOT NULL,
            key_hash TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            PRIMARY KEY(source, key_hash)
        );
        """.trimIndent(),
        // 3: where a voice note's text came from. The text itself is the item's text (so full text, vectors, extraction, sensitivity
        // and cards treat it like typed text); this row says which model wrote it, in what language, how sure it was, and whether the
        // person has corrected it (a corrected transcript is never overwritten by a later run).
        """
        CREATE TABLE transcripts(
            item_id TEXT PRIMARY KEY,
            attachment_id TEXT NOT NULL,
            model_id TEXT NOT NULL,
            language TEXT NOT NULL DEFAULT '',
            confidence REAL NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            user_state TEXT NOT NULL DEFAULT 'auto'
        );
        """.trimIndent(),
        // 4: text read from an item's pictures (OCR), kept apart from what the person typed so it can be shown with its source and
        // confidence, replaced when read again, and forgotten with the item. Inside the encrypted database like all other text.
        """
        CREATE TABLE recognized_text(
            id TEXT PRIMARY KEY,
            item_id TEXT NOT NULL,
            attachment_id TEXT,
            kind TEXT NOT NULL,
            text TEXT NOT NULL,
            confidence REAL NOT NULL,
            model_id TEXT NOT NULL,
            created_at INTEGER NOT NULL
        );
        CREATE INDEX recognized_text_item ON recognized_text(item_id);
        """.trimIndent(),
        // 5: a title and a one-line summary made by rules from what was found (auto_title, auto_summary; gist_v is the version of the
        // rules that made them, so a newer build makes them again), and the person's own summary (summary; NULL when they wrote none).
        // The person's own title stays in items.title. Rules never write the person's columns, so an edit is never overwritten.
        """
        ALTER TABLE items ADD COLUMN auto_title TEXT NOT NULL DEFAULT '';
        ALTER TABLE items ADD COLUMN auto_summary TEXT NOT NULL DEFAULT '';
        ALTER TABLE items ADD COLUMN gist_v INTEGER NOT NULL DEFAULT 0;
        ALTER TABLE items ADD COLUMN summary TEXT;
        """.trimIndent(),
        // 6: calls and places (D140, D141). A call and a stay are items (kinds 'call' and 'stay', sources 'call_log' and 'places'), so
        // consent, audit, search and forget treat them like every capture; these tables hold what the item's text cannot: the number,
        // the call's type and length, a stay's rounded centre and times, and the places the person named. Queried by time (the Day page),
        // so both are indexed by their start. Neither table is ever read for another app or an AI provider (D142).
        """
        CREATE TABLE calls(
            item_id TEXT PRIMARY KEY,
            number TEXT NOT NULL,
            name TEXT,
            type TEXT NOT NULL,
            started_at INTEGER NOT NULL,
            duration_s INTEGER NOT NULL,
            presentation TEXT NOT NULL DEFAULT '',
            name_by_user INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX calls_started ON calls(started_at);
        CREATE INDEX calls_number ON calls(number);

        -- A place the person named (state 'named'), or one they asked not to be asked about again (state 'ignored', no name).
        CREATE TABLE places(
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            label TEXT NOT NULL DEFAULT '',
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            radius_m REAL NOT NULL,
            state TEXT NOT NULL DEFAULT 'named',
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );

        -- One stay: the rounded centre of the fixes that made it (never the fixes), how accurate they were, arrival and departure.
        CREATE TABLE stays(
            item_id TEXT PRIMARY KEY,
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            accuracy_m REAL NOT NULL,
            arrived_at INTEGER NOT NULL,
            left_at INTEGER NOT NULL,
            place_id TEXT
        );
        CREATE INDEX stays_arrived ON stays(arrived_at);
        CREATE INDEX stays_place ON stays(place_id);
        """.trimIndent(),
        // 7: what matters to the person (D170 to D174): the people they marked important, their goals, their work and personal labels of
        // apps and people (one table, `kind` says which), and what they told the ranking ("Not important", "More like this"), kept as
        // events so the learned weights can be worked out again, undone feature by feature (`off`), and forgotten with their item.
        """
        CREATE TABLE matters(
            id TEXT PRIMARY KEY,
            kind TEXT NOT NULL,
            target TEXT NOT NULL,
            name TEXT NOT NULL,
            value TEXT NOT NULL DEFAULT '',
            entity_id TEXT,
            ends_at INTEGER,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            UNIQUE(kind, target)
        );

        CREATE TABLE feedback(
            id TEXT PRIMARY KEY,
            ts INTEGER NOT NULL,
            signal TEXT NOT NULL,
            item_id TEXT NOT NULL,
            shown TEXT NOT NULL,
            person TEXT,
            app TEXT,
            goal_id TEXT,
            off TEXT NOT NULL DEFAULT ''
        );
        CREATE INDEX feedback_item ON feedback(item_id);
        """.trimIndent(),
        // 8: screenshots (D190 to D195). What the person decided about a screenshot's full image: keep it ('keep'), or it was removed
        // ('removed', at = when) while its text, facts and a small preview (an attachment of kind 'thumb') stay. One row per item at most;
        // forgotten with the item. And two indexes for the queries that must stay fast over years of screenshots: the waiting picture
        // jobs (newest first, and the oldest for the 5-day line) and a source's items by time (the old-screenshot review). The latter
        // also serves every lookup by source alone, so the older index on source only goes (no query plan needs it).
        """
        CREATE TABLE image_expiry(
            item_id TEXT PRIMARY KEY,
            state TEXT NOT NULL,
            at INTEGER NOT NULL
        );
        CREATE INDEX jobs_kind_state ON jobs(kind, state, created_at);
        CREATE INDEX items_source_created ON items(source, created_at);
        DROP INDEX IF EXISTS items_source;
        """.trimIndent(),
        // 9: a commitment's user state may be 'kept', a to-do the person wrote by hand on a capture's page (D281). No table or column
        // changes; the version moves so that a backup holding one is refused by an older Engram as made by a newer one, not called
        // damaged (D285). The one statement changes nothing.
        """
        UPDATE commitments SET user_state = user_state WHERE 0;
        """.trimIndent(),
        // 10: a capture's digest from Atom, and who wrote each commitment (D350, D351). `digests` holds only what Atom's on-device model
        // made of an item (the rules' title and summary stay in items.auto_title and auto_summary): made again when input_hash (a hash of
        // what it was made from) or template_v changes, never exported, forgotten with its item. `origin` says whose words a commitment
        // is: the rules', Atom's, or the person's (written by hand, or edited). A hand-written to-do keeps user_state 'kept' (D281), the
        // one marker the rules read; the trigger makes sure such a row is always the person's, so the two columns cannot disagree.
        """
        CREATE TABLE digests(
            item_id TEXT PRIMARY KEY,
            summary TEXT NOT NULL DEFAULT '',
            title TEXT NOT NULL DEFAULT '',
            engine TEXT NOT NULL,
            model TEXT NOT NULL DEFAULT '',
            input_hash TEXT NOT NULL,
            template_v INTEGER NOT NULL,
            created_at INTEGER NOT NULL
        );
        ALTER TABLE commitments ADD COLUMN origin TEXT NOT NULL DEFAULT 'rules';
        UPDATE commitments SET origin = 'person' WHERE user_state = 'kept';
        CREATE TRIGGER commitments_origin_insert BEFORE INSERT ON commitments
            WHEN NEW.origin NOT IN ('rules', 'atom', 'person') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
            BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, or a hand-written one that is not the person''s'); END;
        CREATE TRIGGER commitments_origin_update BEFORE UPDATE OF origin, user_state ON commitments
            WHEN NEW.origin NOT IN ('rules', 'atom', 'person') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
            BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, or a hand-written one that is not the person''s'); END;
        """.trimIndent(),
        // 11: a note the person pinned (D419), from the Note screen. 0 or 1, never anything else; a pin drives nothing yet (what is kept
        // and for how long comes later, plan section 1), it only puts the note first on the Memory screen. Exported (format 2 holds
        // schema 10 and 11; a file of schema 10 restores every note unpinned).
        """
        ALTER TABLE items ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1));
        """.trimIndent(),
        // 12: a place's label may be 'hotel' (D424). No table or column changes; the version moves so that a backup holding one is
        // refused by an older Engram as made by a newer one, not called damaged (as schema 9 did for D285). The one statement changes nothing.
        """
        UPDATE places SET label = label WHERE 0;
        """.trimIndent(),
        // 13: what kind of memory a note is (D425, `NoteType`), and who said so (`type_by`: the capture, the person, or, from step 6, an AI;
        // 'ai' is allowed here and never written yet). Every note kept before gets its type from its source, kind and files, by the rules
        // of `NoteType.derive` (a test runs both over every combination). The triggers keep the type to the known set; a later type is a
        // later migration that drops and makes them again. Exported (format 2 holds schemas 10 to 13).
        """
        ALTER TABLE items ADD COLUMN type TEXT NOT NULL DEFAULT 'note';
        ALTER TABLE items ADD COLUMN type_by TEXT NOT NULL DEFAULT 'capture' CHECK (type_by IN ('capture', 'person', 'ai'));
        UPDATE items SET type = CASE
            WHEN source = 'screenshot' THEN 'screenshot'
            WHEN source = 'call_log' THEN 'call'
            WHEN source = 'places' THEN 'place'
            WHEN source = 'calendar' THEN 'event'
            WHEN source = 'notification' THEN 'message'
            WHEN source = 'day_page' THEN 'journal'
            WHEN kind = 'screenshot' THEN 'screenshot'
            WHEN kind = 'voice' THEN 'voice'
            WHEN kind = 'call' THEN 'call'
            WHEN kind = 'stay' THEN 'place'
            WHEN kind = 'event' THEN 'event'
            WHEN kind = 'message' THEN 'message'
            WHEN kind = 'web' THEN 'link'
            WHEN EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = items.id AND a.kind != 'thumb' AND lower(trim(a.mime)) LIKE 'video/%') THEN 'video'
            WHEN EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = items.id AND a.kind != 'thumb' AND lower(trim(a.mime)) LIKE 'image/%') THEN 'photo'
            WHEN EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = items.id AND a.kind != 'thumb' AND lower(trim(a.mime)) LIKE 'audio/%') THEN 'voice'
            WHEN EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = items.id AND a.kind != 'thumb') THEN 'document'
            WHEN kind = 'photo' THEN 'photo'
            ELSE 'note'
        END;
        CREATE TRIGGER items_type_insert BEFORE INSERT ON items WHEN NEW.type NOT IN ('note', 'journal', 'topic', 'learned', 'highlight', 'skill', 'code', 'ai_session', 'screenshot', 'photo', 'video', 'voice', 'link', 'document', 'message', 'event', 'call', 'place')
            BEGIN SELECT RAISE(ABORT, 'a note type this version does not know'); END;
        CREATE TRIGGER items_type_update BEFORE UPDATE OF type ON items WHEN NEW.type NOT IN ('note', 'journal', 'topic', 'learned', 'highlight', 'skill', 'code', 'ai_session', 'screenshot', 'photo', 'video', 'voice', 'link', 'document', 'message', 'event', 'call', 'place')
            BEGIN SELECT RAISE(ABORT, 'a note type this version does not know'); END;
        """.trimIndent(),
        // 14: where each note's thing lives, so it can be opened again there (D426, `Origin`): a web address, a shared file's address, a
        // calendar event, or only the app and the time. 'gallery' is kept for the person's own photos and videos (PR 4) and not written
        // yet. Filled at capture; notes kept before get theirs after an unlock (`Origins.backfill`), from what they hold. Exported.
        """
        CREATE TABLE origins(
            item_id TEXT PRIMARY KEY,
            kind TEXT NOT NULL CHECK (kind IN ('web', 'file', 'calendar', 'app', 'gallery')),
            url TEXT,
            app TEXT,
            location TEXT,
            label TEXT,
            at INTEGER NOT NULL,
            how TEXT NOT NULL CHECK (how IN ('capture', 'screen', 'backfill'))
        );
        """.trimIndent(),
        // 15: what Engram knows about the person, one line each (D439, spec/cosmos-link-v1-memory.md section 2.1): a fact, a preference
        // or a lesson, with when it was true. A newer fact closes an older one (`valid_to`, `superseded_by`); nothing a caller sends
        // deletes one. A guess (`origin = 'inferred'`) is `gated` until the person confirms it or it was said on three days
        // (`seen_days`, local days). `norm` is the text as two facts are compared ([FactRules.norm]). `author` is who wrote it: the
        // person, Engram, or the calling app's pinned name or package. `fact_rejections` keeps, as a hash only, each text the person
        // marked "Not true", so it is refused from then on. Both exported.
        """
        CREATE TABLE facts(
            id TEXT PRIMARY KEY,
            type TEXT NOT NULL CHECK (type IN ('fact', 'pref', 'lesson')),
            text TEXT NOT NULL CHECK (length(text) BETWEEN 1 AND 300),
            norm TEXT NOT NULL,
            about TEXT,
            valid_from INTEGER NOT NULL,
            valid_to INTEGER,
            superseded_by TEXT,
            origin TEXT NOT NULL CHECK (origin IN ('user', 'extracted', 'inferred')),
            confidence REAL,
            gated INTEGER NOT NULL DEFAULT 0 CHECK (gated IN (0, 1)),
            seen_days TEXT NOT NULL DEFAULT '',
            source TEXT NOT NULL,
            author TEXT NOT NULL,
            note_id TEXT,
            sensitive TEXT CHECK (sensitive IS NULL OR sensitive IN ('health', 'money', 'identity', 'beliefs', 'intimate', 'location', 'legal')),
            in_profile INTEGER NOT NULL DEFAULT 1 CHECK (in_profile IN (0, 1)),
            pinned INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1)),
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );
        CREATE INDEX facts_norm ON facts(norm);
        CREATE INDEX facts_note ON facts(note_id) WHERE note_id IS NOT NULL;
        CREATE TABLE fact_rejections(hash TEXT PRIMARY KEY, created_at INTEGER NOT NULL);
        """.trimIndent(),
        // 16: to-dos and sessions from other apps (D441, spec/cosmos-link-v1-memory.md sections 2.2, 3.4 and 3.10), kept in the one
        // to-do table there is, so Home, the Day page, the backup and every forget see them as they see the person's own. A commitment
        // gains who sent it (`author`, the calling app as Engram knows it; required when `origin = 'app'`), the label it gave
        // (`label`, its `from`), when the person wants to be reminded (`remind_at`), when it was ticked off (`done_at`) and when it
        // last changed (`updated_at`; null: not since it was written). The triggers keep the last two true for every writer: a tick
        // that does not set `done_at` gets the time of the tick, a to-do opened again loses it, and a change that does not set
        // `updated_at` gets the time of the change. All exported.
        """
        ALTER TABLE commitments ADD COLUMN author TEXT;
        ALTER TABLE commitments ADD COLUMN label TEXT;
        ALTER TABLE commitments ADD COLUMN remind_at INTEGER;
        ALTER TABLE commitments ADD COLUMN done_at INTEGER;
        ALTER TABLE commitments ADD COLUMN updated_at INTEGER;
        CREATE INDEX commitments_author ON commitments(author) WHERE author IS NOT NULL;
        DROP TRIGGER commitments_origin_insert;
        DROP TRIGGER commitments_origin_update;
        CREATE TRIGGER commitments_origin_insert BEFORE INSERT ON commitments
            WHEN NEW.origin NOT IN ('rules', 'atom', 'person', 'app') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
                OR (NEW.origin = 'app' AND NEW.author IS NULL)
            BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, a hand-written one that is not the person''s, or an app''s without its author'); END;
        CREATE TRIGGER commitments_origin_update BEFORE UPDATE OF origin, user_state, author ON commitments
            WHEN NEW.origin NOT IN ('rules', 'atom', 'person', 'app') OR (NEW.user_state = 'kept' AND NEW.origin != 'person')
                OR (NEW.origin = 'app' AND NEW.author IS NULL)
            BEGIN SELECT RAISE(ABORT, 'a commitment of no known origin, a hand-written one that is not the person''s, or an app''s without its author'); END;
        CREATE TRIGGER commitments_done_at_set AFTER UPDATE OF state ON commitments
            WHEN NEW.state = 'done' AND OLD.state != 'done' AND NEW.done_at IS OLD.done_at
            BEGIN UPDATE commitments SET done_at = CAST(ROUND((julianday('now') - 2440587.5) * 86400000) AS INTEGER) WHERE id = NEW.id; END;
        CREATE TRIGGER commitments_done_at_clear AFTER UPDATE OF state ON commitments
            WHEN NEW.state != 'done' AND NEW.done_at IS NOT NULL
            BEGIN UPDATE commitments SET done_at = NULL WHERE id = NEW.id; END;
        CREATE TRIGGER commitments_updated_at AFTER UPDATE OF what, due_at, state, user_state, origin, entity_id, label, remind_at, done_at ON commitments
            WHEN NEW.updated_at IS OLD.updated_at
            BEGIN UPDATE commitments SET updated_at = CAST(ROUND((julianday('now') - 2440587.5) * 86400000) AS INTEGER) WHERE id = NEW.id; END;
        """.trimIndent(),
        // 17: the reminders Engram worked out and what became of them (spec/cosmos-link-v1-memory.md sections 5, 6.6 and 6.9). State
        // only: no title and no person, because the live signal carries those when a reminder is posted, and the `id` (spec 6.9) already
        // stands for the one person it is for. `kind` is the signal's kind; `state` is where the reminder is in its life
        // (pending -> posted -> ended, or held back as a weekly summary, cancelled, or expired); `outcome` is how it ended, which
        // section 6.6 counts to decide when to ease off. `prepared_id` and `task_id` name Atom's work on it (section 5), and `retry_at`
        // is when to post it again inside the early window (5.3). The first ending wins (6.9). Exported (6.4), so a restored phone does
        // not nudge again for a reminder already answered.
        """
        CREATE TABLE nudges(
            id TEXT PRIMARY KEY,
            signal_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            occurrence_day INTEGER NOT NULL,
            at INTEGER NOT NULL,
            state TEXT NOT NULL CHECK (state IN ('pending', 'posted', 'ended', 'held', 'cancelled', 'expired')),
            outcome TEXT CHECK (outcome IS NULL OR outcome IN ('tap', 'done', 'dismissed', 'swipe', 'none', 'not_now')),
            prepared_id TEXT,
            task_id TEXT,
            retry_at INTEGER,
            posted_at INTEGER,
            answered_at INTEGER,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );
        CREATE INDEX nudges_kind ON nudges(kind);
        CREATE INDEX nudges_posted ON nudges(posted_at) WHERE posted_at IS NOT NULL;
        """.trimIndent(),
    )

    init { check(MIGRATIONS.size == VERSION) }

    /**
     * Indexes that need no schema version (D151): only `CREATE INDEX IF NOT EXISTS`, run on every open after the migrations, so a
     * database made by an earlier build gets them at its next open. Never a table or a column (those are migrations, and the export
     * must know them). The Day page reads each source of a day through an index on time; these are the two time columns it reads that
     * had none: when a calendar event starts (`items.due_at`) and when a promise is due (`commitments.due_at`).
     */
    val INDEXES: String = """
        CREATE INDEX IF NOT EXISTS items_due ON items(due_at) WHERE due_at IS NOT NULL;
        CREATE INDEX IF NOT EXISTS commitments_due ON commitments(due_at) WHERE due_at IS NOT NULL;
    """.trimIndent()

    /**
     * Brings [db] to the current version, then makes sure of [INDEXES]. Safe to call on every open. Returns why the indexes could not
     * be made (a nearly full phone: SQLITE_FULL), or null: they only make the Day page faster, so a failure never stops the memory from
     * opening; they are tried again at the next open, and the caller notes the failure in the activity log.
     */
    fun migrate(db: SqlDb, indexes: String = INDEXES): Throwable? {
        val current = db.queryOne("PRAGMA user_version") { it.getInt(0) } ?: 0
        check(current <= VERSION) { "database is from a newer Engram (schema $current, this build knows $VERSION)" }
        for (v in current until VERSION) {
            db.transaction {
                db.executeScript(MIGRATIONS[v])
                db.execute("PRAGMA user_version = ${v + 1}")
            }
        }
        return ensureIndexes(db, indexes)
    }

    /** Runs [script] (index statements only) in one transaction; a failure is rolled back and returned, never thrown. */
    fun ensureIndexes(db: SqlDb, script: String = INDEXES): Throwable? =
        runCatching { db.transaction { db.executeScript(script) } }.exceptionOrNull()
}
