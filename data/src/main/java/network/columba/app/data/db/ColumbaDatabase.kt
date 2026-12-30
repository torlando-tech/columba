package network.columba.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.db.dao.BlockedPeerDao
import network.columba.app.data.db.dao.ContactDao
import network.columba.app.data.db.dao.ConversationDao
import network.columba.app.data.db.dao.CustomThemeDao
import network.columba.app.data.db.dao.DraftDao
import network.columba.app.data.db.dao.InterfaceFirstSeenDao
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.dao.MessageDao
import network.columba.app.data.db.dao.OfflineMapRegionDao
import network.columba.app.data.db.dao.PeerActivityDao
import network.columba.app.data.db.dao.PeerIconDao
import network.columba.app.data.db.dao.PeerIdentityDao
import network.columba.app.data.db.dao.PendingDeliveryStatusDao
import network.columba.app.data.db.dao.PreferredPropagationNodeDao
import network.columba.app.data.db.dao.RelayHealthDao
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.db.dao.RmspServerDao
import network.columba.app.data.db.dao.CallHistoryDao
import network.columba.app.data.db.dao.CallHistoryDeletionDao
import network.columba.app.data.db.dao.ThreadDao
import network.columba.app.data.db.entity.CallHistoryDeletionEntity
import network.columba.app.data.db.entity.CallHistoryEntity
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.AnnounceInterfaceSightingEntity
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.CustomThemeEntity
import network.columba.app.data.db.entity.DraftEntity
import network.columba.app.data.db.entity.InterfaceFirstSeenEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.OfflineMapRegionEntity
import network.columba.app.data.db.entity.PeerActivityEntity
import network.columba.app.data.db.entity.PeerActivityEventEntity
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.db.entity.PendingDeliveryStatusEntity
import network.columba.app.data.db.entity.PreferredPropagationNodeEntity
import network.columba.app.data.db.entity.RelayHealthEntity
import network.columba.app.data.db.entity.ReceivedLocationEntity
import network.columba.app.data.db.entity.RmspServerEntity
import network.columba.app.data.db.entity.SignatureEvidenceChunkEntity
import network.columba.app.data.db.entity.ThreadEntity

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        SignatureEvidenceChunkEntity::class,
        AnnounceEntity::class,
        AnnounceInterfaceSightingEntity::class,
        PeerIdentityEntity::class,
        PeerIconEntity::class,
        ContactEntity::class,
        CustomThemeEntity::class,
        LocalIdentityEntity::class,
        ReceivedLocationEntity::class,
        OfflineMapRegionEntity::class,
        RmspServerEntity::class,
        CallHistoryEntity::class,
        CallHistoryDeletionEntity::class,
        DraftEntity::class,
        BlockedPeerEntity::class,
        InterfaceFirstSeenEntity::class,
        PeerActivityEntity::class,
        PeerActivityEventEntity::class,
        PendingDeliveryStatusEntity::class,
        PreferredPropagationNodeEntity::class,
        ThreadEntity::class,
        RelayHealthEntity::class,
    ],
    version = 16,
    exportSchema = true,
)
// Room DB facade: one accessor per DAO; count grows with every new table, not complexity.
@Suppress("TooManyFunctions")
abstract class ColumbaDatabase : RoomDatabase() {
    companion object {
        /**
         * v1 → v2: split reactions out of `fieldsJson` overload into a
         * dedicated `reactionsJson` column.
         *
         * Prior shape (in `fieldsJson`):
         *   `{"16": {"reactions": {"👍": [sender_hex, ...]}, "reply_to": "..."}}`
         *
         * New shape:
         *   `reactionsJson = {"👍": [sender_hex, ...]}` (flat — no wrapper)
         *   `fieldsJson`   = same as before but with the `reactions` key
         *                    stripped out of `fields[16]` (and field 16
         *                    removed entirely if it becomes empty).
         *
         * Backfill happens row-by-row in Kotlin (json1's `json_remove` would
         * also work, but the parsed-rebuild path here keeps both the strip
         * and the copy in a single deterministic place + survives
         * malformed fieldsJson without aborting the migration).
         *
         * Migration is best-effort: malformed/unparseable `fieldsJson`
         * rows keep their original blob and just get a null
         * `reactionsJson`. UI parse path tolerates either being null.
         */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE messages ADD COLUMN reactionsJson TEXT")

                    db.query(
                        "SELECT id, identityHash, fieldsJson FROM messages " +
                            "WHERE fieldsJson IS NOT NULL AND fieldsJson LIKE '%reactions%'",
                    ).use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow("id")
                        val identityCol = cursor.getColumnIndexOrThrow("identityHash")
                        val fieldsCol = cursor.getColumnIndexOrThrow("fieldsJson")
                        while (cursor.moveToNext()) {
                            val id = cursor.getString(idCol)
                            val identityHash = cursor.getString(identityCol)
                            val fieldsJson = cursor.getString(fieldsCol) ?: continue

                            val (newFieldsJson, reactionsJson) =
                                splitReactionsOutOfFieldsJson(fieldsJson) ?: continue

                            db.execSQL(
                                "UPDATE messages SET fieldsJson = ?, reactionsJson = ? " +
                                    "WHERE id = ? AND identityHash = ?",
                                arrayOf<Any?>(newFieldsJson, reactionsJson, id, identityHash),
                            )
                        }
                    }
                }
            }

        /**
         * v2 → v3: add the durable source of truth for verified inbound
         * peer activity. Only local reception timestamps are backfilled.
         */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `peer_activity` (" +
                            "`destinationHash` TEXT NOT NULL, " +
                            "`lastReceivedAt` INTEGER NOT NULL, " +
                            "`activityType` TEXT NOT NULL, " +
                            "PRIMARY KEY(`destinationHash`))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `peer_activity_events` (" +
                            "`eventId` TEXT NOT NULL, PRIMARY KEY(`eventId`))",
                    )
                    // Existing messages/proofs must be marked as already admitted so
                    // backend replay after upgrade cannot make them look newly received.
                    db.execSQL(
                        "INSERT OR IGNORE INTO peer_activity_events(eventId) " +
                            "SELECT 'message:' || LOWER(id) FROM messages WHERE isFromMe = 0",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO peer_activity_events(eventId) " +
                            "SELECT 'proof:' || LOWER(id) FROM messages " +
                            "WHERE isFromMe = 1 AND LOWER(status) = 'delivered'",
                    )
                    val maxTrustedReceivedAt = System.currentTimeMillis() + 5 * 60 * 1000L
                    backfillPeerActivity(
                        db,
                        "SELECT LOWER(destinationHash) AS hash, MAX(lastSeenTimestamp) AS receivedAt " +
                            "FROM announces WHERE lastSeenTimestamp > 0 " +
                            "AND lastSeenTimestamp <= $maxTrustedReceivedAt " +
                            "GROUP BY LOWER(destinationHash)",
                        "ANNOUNCE",
                    )
                    backfillPeerActivity(
                        db,
                        "SELECT LOWER(conversationHash) AS hash, MAX(receivedAt) AS receivedAt " +
                            "FROM messages WHERE isFromMe = 0 AND receivedAt IS NOT NULL " +
                            "AND receivedAt > 0 AND receivedAt <= $maxTrustedReceivedAt " +
                            "GROUP BY LOWER(conversationHash)",
                        "MESSAGE",
                    )
                }
            }

        /**
         * v3 → v4: retain recent accepted-path history by interface type.
         * Existing announces are backfilled with their current interface so
         * stable filtering works immediately after upgrade.
         */
        val MIGRATION_3_4: Migration =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `announce_interface_sightings` (
                            `destinationHash` TEXT NOT NULL,
                            `interfaceType` TEXT NOT NULL,
                            `receivingInterface` TEXT,
                            `lastSeenTimestamp` INTEGER NOT NULL,
                            `hops` INTEGER NOT NULL,
                            PRIMARY KEY(`destinationHash`, `interfaceType`),
                            FOREIGN KEY(`destinationHash`) REFERENCES `announces`(`destinationHash`)
                                ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_announce_interface_sightings_destinationHash` " +
                            "ON `announce_interface_sightings` (`destinationHash`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_announce_interface_sightings_interfaceType_lastSeenTimestamp` " +
                            "ON `announce_interface_sightings` (`interfaceType`, `lastSeenTimestamp`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_announce_interface_sightings_lastSeenTimestamp` " +
                            "ON `announce_interface_sightings` (`lastSeenTimestamp`)",
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO announce_interface_sightings
                            (destinationHash, interfaceType, receivingInterface, lastSeenTimestamp, hops)
                        SELECT
                            destinationHash,
                            CASE
                                WHEN receivingInterfaceType IN ('AUTO', 'AUTO_INTERFACE') THEN 'AUTO'
                                WHEN receivingInterfaceType = 'TCP_CLIENT' THEN 'TCP_CLIENT'
                                WHEN receivingInterfaceType = 'TCP_SERVER' THEN 'TCP_SERVER'
                                WHEN receivingInterfaceType IN ('BLE', 'ANDROID_BLE') THEN 'BLE'
                                WHEN receivingInterfaceType = 'RNODE' THEN 'RNODE'
                                WHEN receivingInterfaceType = 'SHARED_INSTANCE' THEN 'SHARED_INSTANCE'
                                WHEN lower(receivingInterface) LIKE '%autointerface%' OR
                                     lower(receivingInterface) LIKE '%auto discovery%' THEN 'AUTO'
                                WHEN lower(receivingInterface) LIKE '%rnode%' OR
                                     lower(receivingInterface) LIKE '%kiss%' OR
                                     lower(receivingInterface) LIKE '%lora%' OR
                                     lower(receivingInterface) LIKE '%weave%' THEN 'RNODE'
                                WHEN lower(receivingInterface) LIKE '%tcpserver%' THEN 'TCP_SERVER'
                                WHEN lower(receivingInterface) LIKE '%tcpclient%' OR
                                     lower(receivingInterface) LIKE '%tcpinterface%' OR
                                     lower(receivingInterface) LIKE '%backbone%' THEN 'TCP_CLIENT'
                                WHEN lower(receivingInterface) LIKE '%androidble%' OR
                                     lower(receivingInterface) LIKE '%ble%' OR
                                     lower(receivingInterface) LIKE '%bluetooth%' THEN 'BLE'
                                WHEN lower(receivingInterface) LIKE '%shared instance%' THEN 'SHARED_INSTANCE'
                                ELSE 'UNKNOWN'
                            END,
                            receivingInterface,
                            lastSeenTimestamp,
                            hops
                        FROM announces
                        """.trimIndent(),
                    )
                    // Persist the same canonical value on the parent so current-path
                    // fallback remains filterable after the 30-day sighting expires.
                    db.execSQL(
                        "UPDATE announces SET receivingInterfaceType = (" +
                            "SELECT interfaceType FROM announce_interface_sightings sighting " +
                            "WHERE sighting.destinationHash = announces.destinationHash)",
                    )
                }
            }

        private fun backfillPeerActivity(
            db: SupportSQLiteDatabase,
            sourceQuery: String,
            activityType: String,
        ) {
            db.execSQL(
                "INSERT OR REPLACE INTO peer_activity(destinationHash, lastReceivedAt, activityType) " +
                    "SELECT source.hash, source.receivedAt, '$activityType' FROM ($sourceQuery) source " +
                    "LEFT JOIN peer_activity existing ON existing.destinationHash = source.hash " +
                    "WHERE existing.lastReceivedAt IS NULL OR source.receivedAt > existing.lastReceivedAt",
            )
        }

        /** Add the reduced call-history tables. */
        val MIGRATION_4_5: Migration =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `call_history` (
                            `callAttemptId` TEXT NOT NULL,
                            `localIdentityHash` TEXT NOT NULL,
                            `remoteIdentityHash` TEXT NOT NULL,
                            `direction` TEXT NOT NULL,
                            `peerDisplayNameSnapshot` TEXT,
                            `codecProfileCode` INTEGER,
                            `attemptedAt` INTEGER NOT NULL,
                            `ringingAt` INTEGER,
                            `connectedAt` INTEGER,
                            `endedAt` INTEGER,
                            `outcome` TEXT,
                            `inferredEnding` INTEGER NOT NULL,
                            `failureReason` TEXT,
                            `serviceInstanceId` TEXT NOT NULL,
                            PRIMARY KEY(`callAttemptId`),
                            FOREIGN KEY(`localIdentityHash`) REFERENCES `local_identities`(`identityHash`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """,
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `call_history_deletions` (" +
                            "`callAttemptId` TEXT NOT NULL, " +
                            "`localIdentityHash` TEXT NOT NULL, " +
                            "`deletedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`callAttemptId`), " +
                            "FOREIGN KEY(`localIdentityHash`) REFERENCES `local_identities`(`identityHash`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_call_history_localIdentityHash_attemptedAt` " +
                            "ON `call_history` (`localIdentityHash`, `attemptedAt`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_call_history_remoteIdentityHash` ON `call_history` (`remoteIdentityHash`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_call_history_deletions_localIdentityHash` ON `call_history_deletions` (`localIdentityHash`)",
                    )
                }
            }


        /** Add identity-scoped blocking aspect to blocked_peers. */
        val MIGRATION_5_6: Migration =
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE blocked_peers ADD COLUMN routingAspect TEXT")
                }
            }

        /** Add the service-owned durable inbox for pre-row delivery lifecycle events. */
        val MIGRATION_6_7: Migration =
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `pending_delivery_status` (" +
                            "`identityHash` TEXT NOT NULL, `messageHash` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                            "`deliveryMethod` TEXT, `updatedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`identityHash`, `messageHash`))",
                    )
                }
            }

        /**
         * v7 → v8: add the prioritized preferred-propagation-node list. Additive,
         * non-destructive CREATE TABLE; existing relays are NOT migrated in (an empty
         * list = today's behavior; the UI offers a one-time "import current relay").
         */
        val MIGRATION_7_8: Migration =
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `preferred_propagation_nodes` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`destinationHash` TEXT NOT NULL, " +
                            "`priority` INTEGER NOT NULL, " +
                            "`networkRestriction` TEXT NOT NULL, " +
                            "`enabled` INTEGER NOT NULL, " +
                            "`displayName` TEXT, " +
                            "`publicKey` TEXT)",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_preferred_propagation_nodes_destinationHash` " +
                            "ON `preferred_propagation_nodes` (`destinationHash`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_preferred_propagation_nodes_priority` " +
                            "ON `preferred_propagation_nodes` (`priority`)",
                    )
                }
            }

        /**
         * v8 → v9: record *why* a preferred propagation node was last seen unreachable.
         *
         * Three nullable columns are added to `preferred_propagation_nodes`:
         *  - `lastFailureCode`        (INTEGER, null) — raw LXMF `PR_*` state code.
         *  - `lastFailureExplanation` (TEXT, null)    — human-readable reason.
         *  - `lastFailureAt`          (INTEGER, null) — epoch millis of the failure.
         *
         * All are nullable and default to null so every existing row is untouched and reads
         * as "never seen unreachable" — the selection policy only excludes a node when a
         * recent failure is on record. No data backfill is required.
         */
        val MIGRATION_8_9: Migration =
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "ALTER TABLE `preferred_propagation_nodes` " +
                            "ADD COLUMN `lastFailureCode` INTEGER",
                    )
                    db.execSQL(
                        "ALTER TABLE `preferred_propagation_nodes` " +
                            "ADD COLUMN `lastFailureExplanation` TEXT",
                    )
                    db.execSQL(
                        "ALTER TABLE `preferred_propagation_nodes` " +
                            "ADD COLUMN `lastFailureAt` INTEGER",
                    )
                }
            }

        /** v9 → v10: record the original nullable verification flag without backfilling legacy rows. */
        val MIGRATION_9_10: Migration =
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE messages ADD COLUMN signatureVerified INTEGER")
                }
            }

        /**
         * v10 → v11: threads P1 (threads-spec §5) — new `threads` table plus
         * two nullable columns on `messages` / `drafts`. Strictly additive:
         * no data rewrite, every pre-existing message keeps
         * `threadId = NULL` (Main). Ships ahead of the `threads_enabled`
         * feature flag on purpose (additive migrations land early).
         *
         * Renumbered from the P1 branch's v4 → v5 when rebasing onto main
         * (main's v5-v10 landed independently).
         *
         * Index names follow Room's `index_<table>_<columns>` convention so
         * `runMigrationsAndValidate` against the exported v11 schema passes.
         */
        val MIGRATION_10_11: Migration =
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `threads` (
                            `threadId` BLOB NOT NULL,
                            `conversationHash` TEXT NOT NULL,
                            `identityHash` TEXT NOT NULL,
                            `rootMessageId` TEXT,
                            `title` TEXT,
                            `createdAt` INTEGER NOT NULL,
                            `lastActivityAt` INTEGER NOT NULL,
                            `archivedAt` INTEGER,
                            PRIMARY KEY(`conversationHash`, `identityHash`, `threadId`),
                            FOREIGN KEY(`conversationHash`, `identityHash`)
                                REFERENCES `conversations`(`peerHash`, `identityHash`)
                                ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_threads_identityHash_conversationHash_lastActivityAt` " +
                            "ON `threads` (`identityHash`, `conversationHash`, `lastActivityAt`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_threads_rootMessageId` " +
                            "ON `threads` (`rootMessageId`)",
                    )
                    db.execSQL("ALTER TABLE `messages` ADD COLUMN `threadId` BLOB")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_messages_conversationHash_identityHash_threadId_timestamp` " +
                            "ON `messages` (`conversationHash`, `identityHash`, `threadId`, `timestamp`)",
                    )
                    db.execSQL("ALTER TABLE `drafts` ADD COLUMN `threadId` BLOB")
                }
            }

        /**
         * v11 → v12: per-thread drafts (threads-spec §5, P2). The `drafts`
         * primary key gains `threadId` so Main and each thread keep their own
         * unsent composer text. SQLite cannot add a PK column in place, so
         * this is the standard Room table-rebuild: create the new shape, copy
         * rows with `COALESCE(threadId, X'')` (pre-thread drafts belong to
         * Main — the empty-blob sentinel, since PK columns must be NOT NULL),
         * drop, rename, recreate the index. No draft is lost.
         *
         * Renumbered from the P2 branch's v5 → v6 when rebasing onto main.
         *
         * Table/index names and column order follow Room's generated schema
         * so `runMigrationsAndValidate` against the exported v12 schema passes.
         */
        val MIGRATION_11_12: Migration =
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE `drafts_new` (
                            `conversationHash` TEXT NOT NULL,
                            `identityHash` TEXT NOT NULL,
                            `content` TEXT NOT NULL,
                            `updatedTimestamp` INTEGER NOT NULL,
                            `threadId` BLOB NOT NULL,
                            PRIMARY KEY(`conversationHash`, `identityHash`, `threadId`),
                            FOREIGN KEY(`conversationHash`, `identityHash`)
                                REFERENCES `conversations`(`peerHash`, `identityHash`)
                                ON UPDATE NO ACTION ON DELETE CASCADE,
                            FOREIGN KEY(`identityHash`)
                                REFERENCES `local_identities`(`identityHash`)
                                ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT INTO `drafts_new`
                            (conversationHash, identityHash, content, updatedTimestamp, threadId)
                        SELECT conversationHash, identityHash, content, updatedTimestamp,
                               COALESCE(threadId, X'')
                        FROM `drafts`
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE `drafts`")
                    db.execSQL("ALTER TABLE `drafts_new` RENAME TO `drafts`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_drafts_identityHash` " +
                            "ON `drafts` (`identityHash`)",
                    )
                }
            }

        /**
         * v12 → v13: distinguish unknown senders from invalid signatures, retain signed
         * payload evidence, and track durable app-owned notification completion.
         * Historical false results lack a failure reason, so remain UNVERIFIED.
         * Rebuild messages to remove the obsolete flag without requiring SQLite DROP COLUMN;
         * thread grouping and all existing message metadata are preserved.
         *
         * Main v11/v12 contain threads and per-thread drafts; beta v11/v12 instead
         * contain signatureStatus/evidence and then notificationHandled. Beta messages
         * already have their final signature shape and must not be rebuilt or backfilled.
         */
        val MIGRATION_12_13: Migration =
            object : Migration(12, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    if (hasMessageColumn(db, "signatureStatus")) {
                        upgradeBetaThreadsAndNotifications(db)
                        return
                    }
                    db.execSQL(
                        """
                        CREATE TABLE `messages_new` (
                            `id` TEXT NOT NULL,
                            `conversationHash` TEXT NOT NULL,
                            `identityHash` TEXT NOT NULL,
                            `content` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `isFromMe` INTEGER NOT NULL,
                            `status` TEXT NOT NULL,
                            `isRead` INTEGER NOT NULL,
                            `fieldsJson` TEXT,
                            `reactionsJson` TEXT,
                            `deliveryMethod` TEXT,
                            `errorMessage` TEXT,
                            `replyToMessageId` TEXT,
                            `receivedHopCount` INTEGER,
                            `receivedInterface` TEXT,
                            `receivedRssi` INTEGER,
                            `receivedSnr` REAL,
                            `receivedAt` INTEGER,
                            `sentInterface` TEXT,
                            `signatureStatus` TEXT,
                            `notificationHandled` INTEGER NOT NULL DEFAULT 1,
                            `threadId` BLOB,
                            PRIMARY KEY(`id`, `identityHash`),
                            FOREIGN KEY(`conversationHash`, `identityHash`)
                                REFERENCES `conversations`(`peerHash`, `identityHash`) ON UPDATE NO ACTION ON DELETE CASCADE,
                            FOREIGN KEY(`identityHash`)
                                REFERENCES `local_identities`(`identityHash`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """,
                    )
                    db.execSQL(
                        """
                        INSERT INTO `messages_new` (
                            id, conversationHash, identityHash, content, timestamp, isFromMe, status, isRead,
                            fieldsJson, reactionsJson, deliveryMethod, errorMessage, replyToMessageId,
                            receivedHopCount, receivedInterface, receivedRssi, receivedSnr, receivedAt, sentInterface,
                            signatureStatus, threadId
                        )
                        SELECT id, conversationHash, identityHash, content, timestamp, isFromMe, status, isRead,
                            fieldsJson, reactionsJson, deliveryMethod, errorMessage, replyToMessageId,
                            receivedHopCount, receivedInterface, receivedRssi, receivedSnr, receivedAt, sentInterface,
                            CASE signatureVerified WHEN 1 THEN 'VERIFIED' WHEN 0 THEN 'UNVERIFIED' ELSE NULL END,
                            threadId
                        FROM `messages`
                        """,
                    )
                    db.execSQL("DROP TABLE `messages`")
                    db.execSQL("ALTER TABLE `messages_new` RENAME TO `messages`")
                    createMessageIndexes(db)
                    createSignatureEvidenceTable(db)
                }
            }

        /**
         * Room prefers this direct route over 11 → 12 → 13. That is required for beta
         * v11, whose drafts do not yet have the threadId expected by main's 11 → 12.
         * Main v11 still uses both authoritative main migrations through this route.
         */
        val MIGRATION_11_13: Migration =
            object : Migration(11, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    if (hasMessageColumn(db, "signatureStatus")) {
                        upgradeBetaThreadsAndNotifications(db)
                    } else {
                        MIGRATION_11_12.migrate(db)
                        MIGRATION_12_13.migrate(db)
                    }
                }
            }

        private fun upgradeBetaThreadsAndNotifications(db: SupportSQLiteDatabase) {
            if (!hasMessageColumn(db, "notificationHandled")) {
                db.execSQL("ALTER TABLE messages ADD COLUMN notificationHandled INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    "CREATE INDEX index_messages_identityHash_isFromMe_notificationHandled " +
                        "ON messages(identityHash, isFromMe, notificationHandled)",
                )
            }
            MIGRATION_10_11.migrate(db)
            MIGRATION_11_12.migrate(db)
        }

        private fun hasMessageColumn(
            db: SupportSQLiteDatabase,
            column: String,
        ): Boolean {
            db.query("PRAGMA table_info(messages)").use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) return true
                }
            }
            return false
        }

        private fun createMessageIndexes(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX `index_messages_conversationHash_identityHash` ON `messages` (`conversationHash`, `identityHash`)",
            )
            db.execSQL("CREATE INDEX `index_messages_identityHash` ON `messages` (`identityHash`)")
            db.execSQL("CREATE INDEX `index_messages_timestamp` ON `messages` (`timestamp`)")
            db.execSQL(
                "CREATE INDEX `index_messages_conversationHash_identityHash_timestamp` " +
                    "ON `messages` (`conversationHash`, `identityHash`, `timestamp`)",
            )
            db.execSQL(
                "CREATE INDEX `index_messages_conversationHash_identityHash_isFromMe_isRead` " +
                    "ON `messages` (`conversationHash`, `identityHash`, `isFromMe`, `isRead`)",
            )
            db.execSQL("CREATE INDEX `index_messages_replyToMessageId` ON `messages` (`replyToMessageId`)")
            db.execSQL(
                "CREATE INDEX `index_messages_signatureStatus_conversationHash_id_identityHash` " +
                    "ON `messages` (`signatureStatus`, `conversationHash`, `id`, `identityHash`)",
            )
            db.execSQL(
                "CREATE INDEX `index_messages_identityHash_isFromMe_notificationHandled` " +
                    "ON `messages` (`identityHash`, `isFromMe`, `notificationHandled`)",
            )
            db.execSQL(
                "CREATE INDEX `index_messages_conversationHash_identityHash_threadId_timestamp` " +
                    "ON `messages` (`conversationHash`, `identityHash`, `threadId`, `timestamp`)",
            )
        }

        private fun createSignatureEvidenceTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE `message_signature_evidence` (
                    `messageId` TEXT NOT NULL,
                    `identityHash` TEXT NOT NULL,
                    `chunkIndex` INTEGER NOT NULL,
                    `bytes` BLOB NOT NULL,
                    PRIMARY KEY(`messageId`, `identityHash`, `chunkIndex`),
                    FOREIGN KEY(`messageId`, `identityHash`)
                        REFERENCES `messages`(`id`, `identityHash`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """,
            )
        }

        /**
         * Record which thread owns each conversation's preview (`conversations.lastMessageThreadId`).
         *
         * The preview is whatever message saved last, which is not necessarily
         * the newest one (an outgoing message can finish saving after a newer
         * reply), so the chat list cannot re-derive the preview's thread from
         * per-thread last-message timestamps — tapping a card opened a thread
         * that did not contain the previewed message.
         *
         * Backfill: save order is unrecoverable for existing rows, so each
         * conversation points at the thread of its newest message, and Main
         * (NULL) is the answer when Main owns it.
         */
        val MIGRATION_13_14 =
            object : Migration(13, 14) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `conversations` ADD COLUMN `lastMessageThreadId` BLOB")
                    db.execSQL(
                        """
                        UPDATE conversations SET lastMessageThreadId = (
                            SELECT m.threadId FROM messages m
                            WHERE m.conversationHash = conversations.peerHash
                                AND m.identityHash = conversations.identityHash
                            ORDER BY COALESCE(m.receivedAt, m.timestamp) DESC LIMIT 1
                        )
                        """.trimIndent(),
                    )
                }
            }

        val MIGRATION_14_15: Migration = PeerSenderMigration

        /**
         * v15 → v16: per-identity propagation-node health records
         * (`relay_health`). One row per (identity, node) tracking attempts,
         * verified successes, failure streaks, and retry windows so legacy
         * auto-selected relays get the same failure memory preferred nodes
         * already had. Empty table on upgrade — existing auto assignments are
         * unverified until a fresh retrieval completes.
         */
        val MIGRATION_15_16: Migration =
            object : Migration(15, 16) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `relay_health` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`identityHash` TEXT NOT NULL, " +
                            "`destinationHash` TEXT NOT NULL, " +
                            "`lastAttemptAt` INTEGER, " +
                            "`lastSuccessAt` INTEGER, " +
                            "`consecutiveFailures` INTEGER NOT NULL, " +
                            "`lastFailureReason` TEXT, " +
                            "`retryAfterMs` INTEGER, " +
                            "`accessDenied` INTEGER NOT NULL)",
                    )
                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_relay_health_identityHash_destinationHash` " +
                            "ON `relay_health` (`identityHash`, `destinationHash`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_relay_health_lastSuccessAt` " +
                            "ON `relay_health` (`lastSuccessAt`)",
                    )
                }
            }

        /**
         * Every supported migration route, including the two historical v11/v12 lineages.
         *
         * **Both** processes install this whole array: [DatabaseModule]
         * (app process, Hilt) and `ServiceDatabaseProvider` (the `:reticulum`
         * service process, which cannot use Hilt). Hand-maintained per-process
         * lists drifted and left the service unable to open a database the app
         * process had already upgraded (missing `MIGRATION_11_12` — the
         * Greptile P1 on PR #1224). One list, no drift.
         *
         * Adjacent-chain completeness and the direct v11 route are pinned by `MigrationChainTest`.
         */
        val MIGRATIONS: Array<Migration> =
            arrayOf(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_11_13,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
            )

        /**
         * Extract the `fields[16].reactions` blob out of a legacy
         * `fieldsJson`, returning `(newFieldsJson, reactionsJson)`.
         * Returns null if there is no reactions blob to extract or if
         * `fieldsJson` is unparseable.
         *
         * Public so [MigrationImporter] (in `:app`) can reuse it when
         * importing pre-v2 backup bundles whose messages still carry
         * the legacy overload.
         */
        @Suppress("ReturnCount")
        fun splitReactionsOutOfFieldsJson(fieldsJson: String): Pair<String, String>? =
            try {
                val root = JSONObject(fieldsJson)
                val field16 = root.optJSONObject("16") ?: return null
                val reactions = field16.optJSONObject("reactions") ?: return null
                val reactionsBlob = reactions.toString()

                field16.remove("reactions")
                if (field16.length() == 0) {
                    root.remove("16")
                }
                root.toString() to reactionsBlob
            } catch (_: Exception) {
                null
            }
    }

    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun announceDao(): AnnounceDao

    abstract fun peerIdentityDao(): PeerIdentityDao

    abstract fun peerActivityDao(): PeerActivityDao

    abstract fun peerIconDao(): PeerIconDao

    abstract fun contactDao(): ContactDao

    abstract fun customThemeDao(): CustomThemeDao

    abstract fun localIdentityDao(): LocalIdentityDao

    abstract fun receivedLocationDao(): ReceivedLocationDao

    abstract fun offlineMapRegionDao(): OfflineMapRegionDao

    abstract fun rmspServerDao(): RmspServerDao

    abstract fun draftDao(): DraftDao

    abstract fun blockedPeerDao(): BlockedPeerDao

    abstract fun interfaceFirstSeenDao(): InterfaceFirstSeenDao

    abstract fun callHistoryDao(): CallHistoryDao

    abstract fun callHistoryDeletionDao(): CallHistoryDeletionDao

    abstract fun pendingDeliveryStatusDao(): PendingDeliveryStatusDao

    abstract fun preferredPropagationNodeDao(): PreferredPropagationNodeDao
    abstract fun threadDao(): ThreadDao
    abstract fun relayHealthDao(): RelayHealthDao
}
