package com.embeddablechatbot.android

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.embeddablechatbot.android.core.data.auth.AccessTokenProvider
import com.embeddablechatbot.android.core.data.auth.TokenResult
import com.embeddablechatbot.android.core.data.network.ClientApi
import com.embeddablechatbot.android.core.data.network.InboxMessageDto
import com.embeddablechatbot.android.core.data.network.OpenMessageDto
import com.embeddablechatbot.android.core.data.repository.*
import com.embeddablechatbot.android.core.domain.mail.*
import com.embeddablechatbot.android.core.domain.model.*
import dagger.hilt.android.EntryPointAccessors
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** Opt-in live checks. Restore settings and labels; create only an UNSENT self-addressed QA draft. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FullFeatureDeviceTest {
    @get:Rule val wakeLock = DeviceVerificationWakeLock()
    private val args get() = InstrumentationRegistry.getArguments()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runId get() = requireNotNull(args.getString("qaRunId")).also { require(it.matches(Regex("[A-Za-z0-9_]+"))) }
    private suspend fun app(): BackendVerificationEntryPoint {
        assumeTrue(args.getString("verifyFullFeatures") == "true")
        val app = EntryPointAccessors.fromApplication(context.applicationContext, BackendVerificationEntryPoint::class.java)
        app.startup().awaitReady()
        assertEquals(args.getString("expectedEmail")?.lowercase(), (app.auth().authState.value as? AuthState.SignedIn)?.account?.email?.lowercase())
        assertEquals(args.getString("expectedPlatformUrl"), app.config().config.value.platformUrl)
        return app
    }
    private fun <T> ok(result: Outcome<T>, operation: String): T {
        assertTrue(operation + " failed: " + (result as? Outcome.Err)?.error, result is Outcome.Ok)
        return (result as Outcome.Ok).value
    }
    @Test fun aFoldersSearchPaginationContactsAndCapabilities() = runBlocking {
        withTimeout(180_000) {
            val app=app(); val inbox=app.inbox()
            val status=ok(app.mail().status(app.config().config.value.chatbotId),"mailbox status")
            assertTrue(status.canUseMailTools)
            val report=Properties().apply {
                setProperty("mailboxes",status.mailboxes.size.toString())
                setProperty("outlookConfigured",status.providers.outlook.toString())
                setProperty("imapConfigured",status.providers.imap.toString())
                setProperty("calendarConfigured",status.providers.calendar.toString())
                setProperty("calendarConnected",(status.calendarEmail!=null).toString())
            }
            for(folder in MailFolder.entries) {
                val page=ok(inbox.list(folder,""),"folder "+folder.wire)
                assertNull("Live folder was served from cache",page.savedAt)
                report["folder."+folder.wire]=page.messages.size.toString()
            }
            val first=ok(inbox.list(MailFolder.Inbox,""),"first inbox page")
            first.nextCursor?.let { ok(inbox.list(MailFolder.Inbox,"",it),"inbox pagination") }
            assertTrue(ok(inbox.list(MailFolder.Inbox,"subject:"+runId+"_NoSuchMessage"),"search").messages.isEmpty())
            val contacts=ok(inbox.contacts(),"recipient suggestions")
            assertTrue(contacts.all { it.email.contains("@") }); report["contacts"]=contacts.size.toString()
            ok(app.mail().actions(ActionFilter.Pending),"pending approvals")
            ok(app.mail().actions(ActionFilter.Recent),"recent approvals")
            File(context.getExternalFilesDir(null),"full-feature-coverage.properties").outputStream().use { report.store(it,"Device feature coverage") }
        }
    }
    @Test fun bLabelsCanBeCreatedRenamedRecoloredAndDeleted() = runBlocking {
        withTimeout(90_000) {
            val inbox=app().inbox(); val label=ok(inbox.createLabel(runId),"create QA label")
            try {
                val renamed=ok(inbox.updateLabel(label.id,runId+"_Renamed","#16a766"),"rename and recolor")
                assertEquals(runId+"_Renamed",renamed.name); assertEquals("#16a766",renamed.color)
                assertTrue(ok(inbox.labels(),"list label").any { it.id==label.id && it.name==renamed.name })
            } finally { ok(inbox.deleteLabel(label.id),"delete only QA label") }
            assertTrue(ok(inbox.labels(),"verify label cleanup").none { it.id==label.id })
        }
    }
    @Test fun cAllFiveWritingOperationsReturnText() = runBlocking {
        withTimeout(240_000) {
            val inbox=app().inbox()
            for(task in WritingTask.entries) {
                val text=when(task) {
                    WritingTask.Write -> "Write a short thank-you email for a helpful presentation. Do not send it."
                    WritingTask.Reply -> "Reply politely to this synthetic email: Can we meet at 10 AM tomorrow?"
                    WritingTask.Summary -> "Synthetic update: The project is on time. Testing finishes Friday. The launch is Monday."
                    WritingTask.Grammar -> "The team are ready and we has completed the testing yesterday."
                    WritingTask.Translate -> "Thank you for your help. The meeting is on Friday."
                }
                val output=ok(inbox.write(WritingRequest(task,text,length="Short",language=if(task==WritingTask.Translate)"French" else "English")),"writing "+task.wire)
                assertTrue("Empty "+task.wire+" output",output.trim().length>=10)
            }
        }
    }
    @Test fun dStreamingAndThemeSettingsArePersistedAndRestored() = runBlocking {
        withTimeout(90_000) {
            val app=app(); val prefs=app.preferences(); val original=prefs.preferences.first()
            try { prefs.update { it.copy(streamReplies=!original.streamReplies) }; assertEquals(!original.streamReplies,prefs.preferences.first().streamReplies) }
            finally { prefs.update { it.copy(streamReplies=original.streamReplies) } }
            val remote=ok(app.themeSync().pull(),"read theme")
            if(remote!=null) {
                val changed=remote.copy(mode=if(remote.mode==ThemeMode.Dark)ThemeMode.Light else ThemeMode.Dark)
                try { ok(app.themeSync().push(changed),"save theme"); assertEquals(changed,ok(app.themeSync().pull(),"read saved theme")) }
                finally { ok(app.themeSync().push(remote),"restore theme") }
            }
        }
    }
    private fun zip(vararg entries: Pair<String,String>)=ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name,text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() } }
    }.toByteArray()
    @Test fun eNativePdfExcelPowerPointAndLegacyWordReadersWorkOnPhone() = runBlocking {
        app()
        val bytes=InstrumentationRegistry.getInstrumentation().context.assets.open("device-verification.pdf").use { it.readBytes() }
        val pdf=DevicePdfText(context); assertTrue(pdf.available)
        val extracted=pdf.text(bytes)
        assertTrue("PDF text extraction failed: "+extracted,extracted.orEmpty().contains("verification 42"))
        val xlsx=zip("xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="inlineStr"><is><t>Device budget</t></is></c><c><v>42</v></c></row></sheetData></worksheet>""")
        assertTrue(DeviceDocumentText.text(xlsx).orEmpty().contains("Device budget"))
        val pptx=zip("ppt/slides/slide1.xml" to """<p:sld><a:p><a:r><a:t>Device presentation 42</a:t></a:r></a:p></p:sld>""")
        assertTrue(DeviceDocumentText.text(pptx).orEmpty().contains("Device presentation 42"))
        val header=byteArrayOf(0xD0.toByte(),0xCF.toByte(),0x11,0xE0.toByte(),0xA1.toByte(),0xB1.toByte(),0x1A,0xE1.toByte())
        val doc=header+ByteArray(600)+"This is a synthetic legacy document for device verification.".toByteArray(Charsets.UTF_16LE)+ByteArray(100)
        assertTrue(DeviceDocumentText.text(doc).orEmpty().contains("synthetic legacy document"))
    }
    @Test fun fFormattedDraftWithAttachmentCanBeSavedAndReviewedWithoutSending() = runBlocking {
        withTimeout(90_000) {
            val app=app(); val receiptFile=File(context.getExternalFilesDir(null),"full-feature-draft.properties")
            if(receiptFile.exists()) {
                val existing=Properties().apply { receiptFile.inputStream().use { load(it) } }
                if(existing.getProperty("runId")==runId) {
                    assertTrue(ok(app.mail().actionDetail(existing.getProperty("actionId")),"existing draft").send?.draftExists==true)
                    return@withTimeout
                }
            }
            val email=requireNotNull(args.getString("expectedEmail"))
            val body="**Disposable device verification message.**\n\nNo action is required. This message tests formatting and a small text attachment."
            val attachment=OutgoingAttachment(UUID.randomUUID().toString(),"device-verification.txt","text/plain","Synthetic attachment: verification code 42.".toByteArray())
            val receipt=ok(app.inbox().saveDraft(ComposeDraft(UUID.nameUUIDFromBytes(runId.toByteArray()).toString(),email,runId,body,formatted=true,attachments=listOf(attachment))),"save formatted draft")
            val properties=Properties().apply {
                setProperty("runId",runId);setProperty("actionId",receipt.actionId);setProperty("draftId",receipt.draftId)
                setProperty("to",email);setProperty("subject",runId);setProperty("body",body);setProperty("filename",attachment.filename)
            }
            receiptFile.outputStream().use { properties.store(it,"UNSENT self-addressed QA draft") }
            val detail=ok(app.mail().actionDetail(receipt.actionId),"review draft")
            assertTrue(detail.canApprove); assertEquals(email.lowercase(),detail.account.lowercase())
            assertEquals(listOf(email),detail.send?.to); assertEquals(runId,detail.send?.subject)
            assertTrue(detail.send?.body.orEmpty().contains("Disposable device verification message."))
            assertTrue(detail.send?.attachments.orEmpty().any { it.filename==attachment.filename })
        }
    }
    @Test fun gConfirmationLinkResolvesToThisApp() = runBlocking {
        app()
        val intent=Intent(Intent.ACTION_VIEW,Uri.parse("chatbotmail://auth/email-confirmed"))
        assertEquals(context.packageName,context.packageManager.resolveActivity(intent,0)?.activityInfo?.packageName)
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }
    @Test fun hConnectedMailboxSelectionsRoundTrip() = runBlocking {
        withTimeout(90_000) {
            val app=app(); val original=ok(app.mail().status(app.config().config.value.chatbotId),"initial mailbox").selectedMailbox
            assertNotNull(original)
            try {
                for(box in ok(app.mail().status(app.config().config.value.chatbotId),"mailboxes").mailboxes.filter { it.status==ConnectionStatus.Active }) {
                    ok(app.mail().selectMailbox(box.id),"select mailbox")
                    assertEquals(box.id,ok(app.mail().status(app.config().config.value.chatbotId),"selected mailbox").selectedMailbox?.id)
                }
            } finally { ok(app.mail().selectMailbox(original!!.id),"restore mailbox") }
        }
    }
    @Test fun iOfflineSavedMailIsReadableAndActionsAndSearchStayBlocked() = runBlocking {
        val app=app(); val user=(app.auth().authState.value as AuthState.SignedIn).account.userId
        val folder=File(context.cacheDir,"offline_device_"+UUID.randomUUID()).apply { mkdirs() }
        val isolatedContext=object:ContextWrapper(context) { override fun getNoBackupFilesDir()=folder }
        val cache=MailCache(isolatedContext); val config=app.config()
        val key=user+"|"+config.config.value.platformUrl+"|"+config.config.value.chatbotId
        val tokens=object:AccessTokenProvider {
            override val epoch=0L
            override fun currentUserId()=user
            override suspend fun token():TokenResult=TokenResult.Token("offline-only-never-transmitted",user,epoch)
            override suspend fun refreshAfterUnauthorized(staleToken:String)=token()
        }
        val client=OkHttpClient.Builder().addInterceptor { throw IOException("Intentional offline device test") }.build()
        val offline=InboxRepositoryImpl(ClientApi(client,tokens,config),DevicePdfText(context),cache,app.auth(),config)
        try {
            cache.savePage(key,"inbox|",listOf(InboxMessageDto("qa_offline",subject="Saved verification mail")))
            cache.saveMessage(key,OpenMessageDto("qa_offline",subject="Saved verification mail",body="Offline body 42"))
            assertNotNull(ok(offline.list(MailFolder.Inbox,""),"offline folder").savedAt)
            val message=ok(offline.read("qa_offline"),"offline message")
            assertTrue(message.offline);assertEquals("Offline body 42",message.body)
            assertTrue(offline.list(MailFolder.Inbox,"search") is Outcome.Err)
            assertTrue(offline.change("qa_offline",MailChange.Star,UUID.randomUUID().toString()) is Outcome.Err)
            assertNull(cache.page("different-account","inbox|"))
            cache.forget(key,"qa_offline")
            assertTrue(ok(offline.list(MailFolder.Inbox,""),"updated offline folder").messages.isEmpty())
        } finally { client.dispatcher.executorService.shutdown();client.connectionPool.evictAll();folder.deleteRecursively() }
    }
}
