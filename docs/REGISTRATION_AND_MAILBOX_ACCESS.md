# Account access and optional mailbox connection

Registration and sign-in use the platform's email/password authentication. Any supported email address can register, verify its confirmation email and enter the app.

Bootstrap prepares only the signed-in user's private account. It does not request mailbox status or initiate Google OAuth. A successful preparation opens the app directly and records that this account completed setup on this device. Previously prepared accounts retain the existing offline fallback; first-time offline setup and private-account server errors remain visible.

AI Assistant and prompts are available independently of a mailbox. The Inbox explains that connecting an email account is optional. Mailbox reading, sending and organizing require a connected mailbox and its provider's consent.

An explicit Connect your mailbox action opens mailbox settings. OAuth return links still open those settings to complete the connection. The old connection-onboarding route is retained solely to restore navigation state from earlier APKs safely; it now performs account preparation and enters the app.

Google's testing/production settings apply to connecting Gmail. They do not determine who can create a platform account or enter the app. This change does not claim that Google has approved the Gmail OAuth client for public use.

Validation: authentication view-model tests cover a first account without a mailbox, preparation retry, previously prepared offline access, first-time offline refusal and server errors. The authentication instrumentation suite covers confirmation and setup retry UI.
## Google release state on 4 December 2026

The Google OAuth audience is External / In production, so the named-test-user restriction is removed. Branding ownership verification and sensitive/restricted data-access verification remain incomplete. Production audience status is not Google verification; see RELEASE_STATUS.md for the observed limits.
