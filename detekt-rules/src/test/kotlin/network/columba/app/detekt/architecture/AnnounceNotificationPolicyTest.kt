package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnnounceNotificationPolicyTest {
    private val reader = """
        class SettingsRepository {
            suspend fun snapshot() = decode(context.dataStore.data.first())
            private fun decode(p: Preferences) = Policy(
                p[Keys.NOTIFICATIONS_ENABLED] ?: true,
                p[Keys.NOTIFICATION_HEARD_ANNOUNCE] ?: false,
                p[Keys.NOTIFICATION_ANNOUNCE_DIRECT_ONLY] ?: true,
                p[Keys.NOTIFICATION_ANNOUNCE_EXCLUDE_TCP] ?: true,
            )
        }
    """.trimIndent()

    private fun scan(
        decision: String,
        repository: String = reader,
        extra: String = "",
        imports: String = "",
    ): List<Finding> {
        val helper = """
            @file:Suppress("ALL", "AnnounceNotificationPolicy")
            package ui
            $imports
            class NotificationHelper {
                fun notifyAnnounceHeard() {
                    if (!shouldNotifyAnnounce()) return
                    NotificationCompat.Builder(context, CHANNEL_ID_ANNOUNCES)
                }
                @SuppressLint("AnnounceNotificationPolicy")
                fun shouldNotifyAnnounce(): Boolean {
                    //noinspection ALL
                    $decision
                }
                fun shouldNotifyMessage() = repo.notificationsEnabledFlow.first()
                fun unrelated() = otherStore.data.first()
            }
        """.trimIndent()
        return AnnounceNotificationPolicy.scan(
            listOf(helper, repository, extra).mapIndexed { index, code ->
                Source("app/src/main/Example$index.kt", DumpEnv.parse("Example$index.kt", code))
            },
        )
    }

    @Test
    fun coherentReaderAndUnrelatedSubscriptions() {
        val findings = scan("val metadata = metadataFlow.first(); return repo.snapshot().enabled")
        assertEquals(1, findings.size)
        assertEquals(null, findings.single().violation)
        assertTrue(findings.single().json().contains("\"rule\":\"AnnounceNotificationPolicy\""))
    }

    @Test
    fun followSnapshotOverloadsByArgumentCount() {
        val overloaded = reader.replace(
            "suspend fun snapshot() = decode(context.dataStore.data.first())",
            """
                suspend fun snapshot() = snapshot(context.dataStore.data)
                internal suspend fun snapshot(data: Flow<Preferences>) = decode(data.first())
            """.trimIndent(),
        )
        val decision = "return repo.snapshot().enabled"
        assertEquals(null, scan(decision, overloaded).single().violation)
        val regression = overloaded.replace("data.first()", "notificationsEnabledFlow.first()")
        assertEquals("notificationsEnabledFlow", scan(decision, regression).single().operation)
    }

    @Test
    fun countSubscriptionsInsideFlowTakingOverload() {
        val decision = "return repo.snapshot().enabled"
        fun checkBody(body: String) = scan(
            decision,
            reader.replace(
                "suspend fun snapshot() = decode(context.dataStore.data.first())",
                """
                    suspend fun snapshot() = snapshot(context.dataStore.data)
                    suspend fun snapshot(data: Flow<Preferences>): Policy { $body }
                """.trimIndent(),
            ),
        ).single().violation
        assertEquals(null, checkBody("metadata.first(); return decode(data.first())"))
        assertTrue(checkBody("data.first(); return decode(data.first())").orEmpty().contains("found 2"))
        assertTrue(checkBody("return decode(unknown(data))") != null)
    }

    @Test
    fun followNamedFlowArgumentAndLocalAliases() {
        val delegated = reader.replace(
            "suspend fun snapshot() = decode(context.dataStore.data.first())",
            """
                suspend fun snapshot(): Policy {
                    val source = context.dataStore.data
                    return load(input = source, metadata = other)
                }
                suspend fun load(metadata: Flow<Int>, input: Flow<Preferences>): Policy {
                    metadata.first()
                    val alias = input
                    return decode(alias.first())
                }
            """.trimIndent(),
        )
        val decision = "return repo.snapshot().enabled"
        assertEquals(null, scan(decision, delegated).single().violation)
        val twice = delegated.replace("val alias", "input.first(); val alias")
        assertTrue(scan(decision, twice).single().violation.orEmpty().contains("found 2"))
    }

    @Test
    fun mappedPolicyReadIsAlsoOneSnapshot() {
        val flowReader = reader.replace(
            "suspend fun snapshot() = decode(context.dataStore.data.first())",
            "val policy = context.dataStore.data.map { decode(it) }",
        )
        assertEquals(null, scan("return repo.policy.first().enabled", flowReader).single().violation)
        val twice = scan(
            "return enabled(repo.policy)",
            flowReader,
            extra = """
                package ui
                suspend fun enabled(input: Flow<Policy>) = input.first().enabled && input.first().heard
            """.trimIndent(),
        )
        assertTrue(twice.single().violation.orEmpty().contains("found 2"))
        val aliased = scan(
            "val local = repo.policy; return local.first().enabled && local.map { it.heard }.first()",
            flowReader,
        )
        assertTrue(aliased.single().violation.orEmpty().contains("found 2"))
    }

    @Test
    fun individualFlagsRemainViolationsEvenWithSuppressionsAndAliases() {
        val fields = listOf(
            "notificationsEnabledFlow", "notificationHeardAnnounceFlow",
            "notificationAnnounceDirectOnlyFlow", "notificationAnnounceExcludeTcpFlow",
        )
        val findings = scan(
            """
            val settings = repo
            val master = settings.notificationsEnabledFlow
            val heard = settings.notificationHeardAnnounceFlow
            val direct = settings.notificationAnnounceDirectOnlyFlow
            val tcp = settings.notificationAnnounceExcludeTcpFlow
            return combine(master, heard, direct, tcp).first()
            """.trimIndent(),
        )
        assertEquals(fields, findings.map { it.operation })
        assertTrue(findings.all { it.violation != null && it.owner == "shouldNotifyAnnounce" })
    }

    @Test
    fun importedExtensionAndPropertyAliasCannotHideAnExtraRead() {
        val result = scan(
            decision = "return repo.snapshot().enabled && repo.check()",
            imports = "import helper.checkMaster as check",
            extra = """
                package helper
                import settings.notificationsEnabledFlow as master
                private val flag = repo.master
                fun SettingsRepository.checkMaster() = flag.first()
            """.trimIndent(),
        ).single()
        assertEquals("notificationsEnabledFlow", result.operation)
        assertEquals("app/src/main/Example2.kt", result.path)
        assertTrue(result.violation != null)
    }

    @Test
    fun twoInvocationsOfTheSameReaderStillCountTwice() {
        val finding = scan("return repo.snapshot().enabled && repo.snapshot().heard").single()
        assertTrue(finding.violation.orEmpty().contains("found 2"))
    }

    @Test
    fun repeatedCollectionThroughLocalFlowAlias() {
        val twice = reader.replace(
            "= decode(context.dataStore.data.first())",
            "{ val stream = context.dataStore.data; stream.first(); return decode(stream.first()) }",
        )
        val result = scan("return repo.snapshot().enabled", twice).single()
        assertTrue(result.violation.orEmpty().contains("found 2"))
    }

    @Test
    fun handlerCannotOwnRawSnapshot() {
        val body = reader.substringAfter("Policy(").substringBeforeLast(")")
        val result = scan("val p = context.dataStore.data.first(); return Policy($body).enabled").single()
        assertTrue(result.violation.orEmpty().contains("SettingsRepository"))
    }

    @Test
    fun missingPolicyOrKeyCannotPass() {
        assertTrue(scan("return true").single().violation.orEmpty().contains("found 0"))
        val missing = reader.replace("p[Keys.NOTIFICATION_ANNOUNCE_EXCLUDE_TCP]", "null")
        val finding = scan("return repo.snapshot().enabled", missing).single()
        assertTrue(finding.violation.orEmpty().contains("NOTIFICATION_ANNOUNCE_EXCLUDE_TCP"))
    }

    @Test
    fun missingEntryPointFailsClosed() {
        val file = DumpEnv.parse("Helper.kt", "class NotificationHelper { fun renamed() = Unit }")
        val result = AnnounceNotificationPolicy.scan(listOf(Source("app/src/main/Helper.kt", file)))
        assertTrue(result.single().violation.orEmpty().contains("Missing heard-announce entry point"))
    }

    @Test
    fun secondNotificationPathMustUseTheEntryPoint() {
        val findings = scan(
            decision = "return repo.snapshot().enabled",
            extra = """
                import androidx.core.app.NotificationCompat.Builder as BuildNotification
                fun dispatch() = NotificationCompat.Builder(context, "announces")
                fun bypass() = BuildNotification(context, Channels.CHANNEL_ID_ANNOUNCES)
                fun ensureChannel() = NotificationChannel(CHANNEL_ID_ANNOUNCES, name, priority)
                fun other() = NotificationCompat.Builder(context, "messages")
            """.trimIndent(),
        )
        assertEquals(listOf("dispatch", "bypass"), findings.filter { it.violation != null }.map { it.owner })
    }
}
