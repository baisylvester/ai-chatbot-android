# Physical-device verification

Use a dedicated test mailbox and an unlocked Android device. Preserve the installed app's signing key and update with adb install -r; do not uninstall the user's app or clear its data.

## Build verification

Run verify-genie.cmd --no-pause on Windows. It builds the debug app, runs domain and Android unit tests, runs lint, and builds instrumentation APKs.

## Device suites

The authentication and mail feature APKs contain 11 fixture UI tests. Their AndroidJUnitRunner components are:

- com.embeddablechatbot.android.feature.auth.test/androidx.test.runner.AndroidJUnitRunner
- com.embeddablechatbot.android.feature.mail.test/androidx.test.runner.AndroidJUnitRunner

The app test runner is com.embeddablechatbot.android.debug.test/androidx.test.runner.AndroidJUnitRunner.

The existing six live checks use verifyCloudBackend=true, verifyUnifiedAssistant=true, verifyNativeKnowledge=true, expectedEmail, expectedPlatformUrl, and expectedKnowledgeChatbotId. They cover the signed-in session, provisioning, Inbox, AI writing, general and mailbox-assisted chat, conversation persistence, knowledge citations, and the assistant UI.

### Expanded coverage

Select com.embeddablechatbot.android.FullFeatureDeviceTest,com.embeddablechatbot.android.FullFeatureUiDeviceTest with the runner's class argument. Pass:

- verifyFullFeatures=true
- qaRunId=NativeDeviceQA_<unique_suffix> (letters, numbers and underscores)
- expectedEmail=<signed-in test account>
- expectedPlatformUrl=<configured live HTTPS platform>

The nine integration checks cover ten mail folders, search, pagination when available, recipient suggestions, mailbox capability reporting and selection, label create/rename/recolor/delete, five writing operations, streaming and theme persistence, Android PDF and office-file text readers, formatted draft attachments and approval review, the confirmation deep link, and offline cached reads with blocked searches/actions.

The three UI checks cover prompt search and pinning, composer edits and discard confirmation, and cancelling sign-out and an invalid IMAP form.

These checks restore changed labels, preferences, theme and mailbox selection. Offline-cache checks use an isolated test directory and never disable the phone's network. The draft test creates one UNSENT self-addressed QA draft and writes its receipt to the app's external files directory as full-feature-draft.properties. Reusing a run ID reuses that recorded draft. It never approves a send or Trash request.

## Coverage limits

- Multiple-mailbox switching requires multiple connected mailboxes; one mailbox exercises only idempotent selection.
- Server theme round-trip runs when a remote theme already exists.
- Office-reader fixtures verify the phone's parsers, not every real attachment or document format.
- Fresh-account signup, SMTP delivery and confirmation-email consumption need an expressly chosen test account.
- Real send, scheduled delivery and Trash execution need an approved disposable message and recipient.
- Outlook, IMAP and Calendar consent need provider credentials/authorization. Push needs configured Firebase credentials. Missing configuration is unavailable, not passed.

## Latest run: 3 December 2026

The existing 17 device checks passed on OPPO CPH2695 / Android 16. A clean rebuild ran 158 unit tests successfully; lint reported zero errors and 34 warnings. The corrected confirmation deep link opened the app on the phone.

The expanded 12 checks compile and were partially exercised during subsequent retesting, but a complete passing run has not been established. A chat/writing UI timeout remains an open coverage item. Do not report the full suite as passed without runner logs for every scenario.

## Final build verification - 4 December 2026

Production and debug builds completed. All 159 unit tests passed; release lint reported 0 errors and 34 warnings. Signatures, production package identity, non-debuggable release configuration and the live HTTPS endpoint were checked. The production APK is minified and resource-shrunk. ADB had no connected phone, so these final APKs have no new hardware retest claim.

## Separately approved disposable self-mail test

ApprovedSelfMailDeviceTest is excluded by default. Running it sends a real self-addressed message, schedules then cancels that draft, checks its delivered attachment and organizing actions, and moves only the matching QA message to Trash. Obtain explicit approval for the exact recipient, subject, body, attachment and cleanup before running it.

The test requires verifyApprovedSelfSend=true, qaRunId and approvedQaRunId with identical NativeDeviceQA_ identifiers, expectedEmail and expectedPlatformUrl matching the signed-in app, and the existing full-feature-draft.properties receipt produced by the unsent-draft check. It validates the reviewed draft and never automatically retries an uncertain send. The previously approved self-mail scenario was not executed; compilation is not evidence of delivery or Trash execution.
