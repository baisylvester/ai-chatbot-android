package com.embeddablechatbot.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real signed-in UI, restoring any preference changed by a test. */
@RunWith(AndroidJUnit4::class)
class FullFeatureUiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private fun ready(): BackendVerificationEntryPoint = runBlocking {
        val args=InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("verifyFullFeatures")=="true")
        val app=EntryPointAccessors.fromApplication(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,BackendVerificationEntryPoint::class.java)
        app.startup().awaitReady()
        assertEquals(args.getString("expectedEmail")?.lowercase(), (app.auth().authState.value as? com.embeddablechatbot.android.core.domain.model.AuthState.SignedIn)?.account?.email?.lowercase())
        assertEquals(args.getString("expectedPlatformUrl"), app.config().config.value.platformUrl)
        compose.waitUntil(60_000) { compose.onAllNodesWithContentDescription("Mail folders").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Inbox") and isSelectable() and hasAnySibling(hasText("AI Assistant"))).performClick()
        app
    }
    @Test fun promptSearchAndPinningPersistAndRestore() {
        val app=ready()
        val wasPinned=runBlocking { "update" in app.preferences().preferences.first().favoritePrompts }
        compose.onNodeWithText("Prompts").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Project update")
        compose.onNode(hasText("Project update") and SemanticsMatcher("not a text input") { !it.config.contains(SemanticsProperties.EditableText) }).assertIsDisplayed()
        try {
            if(!wasPinned)compose.onNodeWithContentDescription("Pin prompt").performClick()
            compose.waitUntil(5_000) { runBlocking { "update" in app.preferences().preferences.first().favoritePrompts } }
            compose.onNodeWithText("Pinned").performClick()
            compose.onNode(hasText("Project update") and SemanticsMatcher("not a text input") { !it.config.contains(SemanticsProperties.EditableText) }).assertIsDisplayed()
        } finally {
            if(!wasPinned && runBlocking { "update" in app.preferences().preferences.first().favoritePrompts }) {
                compose.onNodeWithContentDescription("Unpin prompt").performClick()
            }
        }
    }
    @Test fun composerKeepsRapidEditsAndRequiresDiscardConfirmation() {
        ready()
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Compose").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Compose").performClick()
        compose.onNode(hasSetTextAction() and hasText("Subject")).performTextInput("Synthetic device editing test")
        val body="Rapid typing must preserve every character: 0123456789 abcdefghijklmnopqrstuvwxyz."
        val message=compose.onAllNodes(hasSetTextAction()).onLast()
        message.performTextInput(body)
        assertEquals(body,message.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard this unsaved message?").assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        assertEquals(body,compose.onAllNodes(hasSetTextAction()).onLast().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithContentDescription("Mail folders").assertIsDisplayed()
    }
    @Test fun settingsAndImapValidationCanBeCancelledWithoutSigningOut() {
        ready()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Sign out").performScrollTo().performClick()
        compose.onNodeWithText("Sign out? Saved conversations and pending requests on this device will be removed. Your conversations stay on the server.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Account").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Mailbox connection").performScrollTo().performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Loading mailbox status…").fetchSemanticsNodes().isEmpty() }
        val imap=compose.onAllNodesWithText("Connect Yahoo, iCloud or other (IMAP)")
        if(imap.fetchSemanticsNodes().isNotEmpty()) {
            imap.onFirst().performScrollTo().performClick()
            compose.onNode(hasSetTextAction() and hasText("Email address")).performTextInput("not-an-email")
            compose.onNodeWithText("Connect").assertIsNotEnabled()
            compose.onNodeWithText("Cancel").performClick()
        }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Mail folders").assertIsDisplayed()
    }
}
