package com.embeddablechatbot.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.embeddablechatbot.android.core.domain.mail.*
import com.embeddablechatbot.android.core.domain.model.*
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.time.Instant
import java.util.Properties
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Separate explicit opt-in for an approved, self-addressed disposable message. Never runs by default. */
@RunWith(AndroidJUnit4::class)
class ApprovedSelfMailDeviceTest {
    @get:Rule val wakeLock = DeviceVerificationWakeLock()
    private fun <T> ok(result: Outcome<T>, step: String): T {
        assertTrue(step + " failed: " + (result as? Outcome.Err)?.error, result is Outcome.Ok)
        return (result as Outcome.Ok).value
    }
    @Test fun approvedMessageCanBeScheduledCancelledDeliveredAndTrashed() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("verifyApprovedSelfSend") == "true")
        val runId = requireNotNull(args.getString("qaRunId"))
        require(runId.matches(Regex("NativeDeviceQA_[A-Za-z0-9_]+")))
        require(args.getString("approvedQaRunId") == runId)
        val email = requireNotNull(args.getString("expectedEmail"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = EntryPointAccessors.fromApplication(context.applicationContext, BackendVerificationEntryPoint::class.java)
        app.startup().awaitReady()
        assertEquals(email.lowercase(), (app.auth().authState.value as? AuthState.SignedIn)?.account?.email?.lowercase())
        assertEquals(args.getString("expectedPlatformUrl"), app.config().config.value.platformUrl)
        val receiptFile = File(context.getExternalFilesDir(null), "full-feature-draft.properties")
        val receipt = Properties().apply { receiptFile.inputStream().use { load(it) } }
        assertEquals(runId, receipt.getProperty("runId"))
        assertEquals(email, receipt.getProperty("to"))
        assertEquals(runId, receipt.getProperty("subject"))
        assertEquals("device-verification.txt", receipt.getProperty("filename"))
        val actionId = requireNotNull(receipt.getProperty("actionId"))
        fun record(key: String, value: String) {
            receipt.setProperty(key, value)
            receiptFile.outputStream().use { receipt.store(it, "Approved self-addressed disposable QA message") }
        }
        suspend fun pace() = delay(6_000) // Preserve the service's per-user mutation rate limit.
        suspend fun detail() = ok(app.mail().actionDetail(actionId), "review QA draft")
        fun checkDraft(reviewed: MailActionDetail) {
            assertEquals(email.lowercase(), reviewed.account.lowercase())
            val draft = requireNotNull(reviewed.send)
            assertEquals(receipt.getProperty("draftId"), draft.draftId)
            assertEquals(listOf(email), draft.to)
            assertTrue(draft.cc.isEmpty() && draft.bcc.isEmpty())
            assertEquals(runId, draft.subject)
            assertEquals(receipt.getProperty("body").replace("**", "").trim(), draft.body.trim())
            assertEquals(listOf("device-verification.txt"), draft.attachments.map { it.filename })
        }
        withTimeout(600_000) {
            var reviewed = detail()
            if (reviewed.action.status == MailActionStatus.Pending) {
                checkDraft(reviewed)
                if (receipt.getProperty("scheduleCancelled") != "true") {
                    try {
                        pace()
                        val scheduled = ok(app.mail().approve(actionId, requireNotNull(reviewed.version), Instant.now().plusSeconds(86_400)), "schedule QA draft")
                        assertEquals(MailActionStatus.Scheduled, scheduled.status)
                        assertNotNull(scheduled.scheduledFor)
                        assertEquals(MailActionStatus.Scheduled, detail().action.status)
                    } finally {
                        // Always cancel the distant schedule, even if an assertion fails.
                        if (detail().action.status == MailActionStatus.Scheduled) {
                            pace()
                            assertEquals(MailActionStatus.Pending, ok(app.mail().unschedule(actionId), "cancel QA schedule").status)
                        }
                    }
                    record("scheduleCancelled", "true")
                    println("APPROVED_SELF_MAIL schedule=true cancelled=true")
                }
                reviewed = detail()
                checkDraft(reviewed)
                assertTrue(reviewed.canApprove)
                pace()
                val sent = ok(app.mail().approve(actionId, requireNotNull(reviewed.version)), "send approved QA draft")
                record("sendResult", sent.status.name)
                // Never retry an uncertain send; reruns inspect the existing action.
            }
            withTimeout(90_000) {
                while (true) {
                    val state = detail().action.status
                    if (state == MailActionStatus.Done) break
                    assertTrue("QA delivery is $state; do not resend", state == MailActionStatus.Processing)
                    delay(2_000)
                }
            }
            record("sendResult", "Done")
            val inbox = app.inbox()
            var id = receipt.getProperty("deliveredMessageId")
            if (id == null) {
                withTimeout(90_000) {
                    while (id == null) {
                        val matches = ok(inbox.list(MailFolder.Inbox, "subject:$runId"), "find delivered QA mail").messages.filter { it.subject == runId }
                        assertTrue("Unexpected duplicate QA message; stop for review", matches.size <= 1)
                        id = matches.singleOrNull()?.id
                        if (id == null) delay(3_000)
                    }
                }
                record("deliveredMessageId", requireNotNull(id))
            }
            val messageId = requireNotNull(id)
            if (receipt.getProperty("trashed") == "true") {
                assertTrue(ok(inbox.list(MailFolder.Trash, "subject:$runId"), "verify QA Trash").messages.any { it.id == messageId })
                return@withTimeout
            }
            val message = ok(inbox.read(messageId), "read delivered QA message")
            assertFalse(message.offline)
            assertEquals(runId, message.summary.subject)
            assertTrue(message.to.contains(email, ignoreCase = true))
            assertTrue(message.summary.from.contains(email, ignoreCase = true))
            assertTrue(message.body.contains("Disposable device verification message."))
            val attachment = message.attachments.single { it.filename == "device-verification.txt" }
            val downloaded = ok(inbox.attachment(messageId, attachment.partId), "download QA attachment")
            assertEquals("Synthetic attachment: verification code 42.", downloaded.bytes.toString(Charsets.UTF_8))
            assertTrue(ok(inbox.attachmentText(messageId, attachment.partId), "extract received QA attachment").text.contains("verification code 42"))
            println("APPROVED_SELF_MAIL delivered=true attachmentDownload=true attachmentText=true")

            suspend fun change(change: MailChange) {
                pace()
                val result = ok(inbox.change(messageId, change, UUID.nameUUIDFromBytes("$runId:" .plus(change.wire).toByteArray()).toString()), change.wire)
                assertFalse(result.waitingForApproval)
            }
            change(MailChange.Star)
            assertTrue(ok(inbox.read(messageId), "verify star").summary.starred)
            change(MailChange.Unstar)
            assertFalse(ok(inbox.read(messageId), "verify unstar").summary.starred)
            change(MailChange.Unread)
            assertTrue(ok(inbox.read(messageId), "verify unread").summary.unread)
            change(MailChange.Read)
            assertFalse(ok(inbox.read(messageId), "verify read").summary.unread)
            pace(); ok(inbox.pin(messageId), "pin QA message")
            try { assertTrue(ok(inbox.pinned(), "verify QA pin").any { it.id == messageId }) }
            finally { pace(); ok(inbox.unpin(messageId), "remove QA pin") }
            assertFalse(ok(inbox.pinned(), "verify removed QA pin").any { it.id == messageId })

            pace()
            val label = ok(inbox.createLabel(runId + "_delivery"), "create QA delivery label")
            try {
                pace(); ok(inbox.relabel(listOf(messageId), listOf(label.id), emptyList()), "label QA message")
                assertTrue(label.id in ok(inbox.read(messageId), "verify QA label").summary.labelIds)
                pace(); ok(inbox.relabel(listOf(messageId), emptyList(), listOf(label.id)), "remove QA label")
                assertFalse(label.id in ok(inbox.read(messageId), "verify removed QA label").summary.labelIds)
            } finally { pace(); ok(inbox.deleteLabel(label.id), "delete QA delivery label") }
            change(MailChange.Archive)
            try { assertTrue(ok(inbox.list(MailFolder.Archive, "subject:$runId"), "verify QA archive").messages.any { it.id == messageId }) }
            finally { change(MailChange.Inbox) }
            assertTrue(ok(inbox.list(MailFolder.Inbox, "subject:$runId"), "verify QA returned to Inbox").messages.any { it.id == messageId })
            println("APPROVED_SELF_MAIL star=true unread=true pin=true relabel=true archive=true restored=true")

            pace()
            val trash = ok(inbox.change(messageId, MailChange.Trash, UUID.nameUUIDFromBytes("$runId:trash".toByteArray()).toString()), "request QA Trash")
            assertTrue(trash.waitingForApproval)
            val trashId = requireNotNull(trash.actionId)
            record("trashActionId", trashId)
            val trashReview = ok(app.mail().actionDetail(trashId), "review QA Trash")
            assertEquals(MailActionKind.Trash, trashReview.action.kind)
            assertEquals(email.lowercase(), trashReview.account.lowercase())
            assertEquals(listOf(messageId), trashReview.trash?.messages?.map { it.id })
            assertEquals(listOf(runId), trashReview.trash?.messages?.map { it.subject })
            assertTrue(trashReview.trash?.missing.orEmpty().isEmpty())
            assertTrue(trashReview.canApprove)
            pace()
            assertEquals(MailActionStatus.Done, ok(app.mail().approve(trashId, requireNotNull(trashReview.version)), "approve only QA Trash").status)
            assertTrue(ok(inbox.list(MailFolder.Trash, "subject:$runId"), "verify QA in Trash").messages.any { it.id == messageId })
            record("trashed", "true")
            println("APPROVED_SELF_MAIL trashReview=true trashExecution=true onlyApprovedMessage=true")
        }
    }
}