# Release status - 4 December 2026

Version 1.0.0 (versionCode 1) was built against the live HTTPS platform. Both APK signatures were verified.

- Production: com.embeddablechatbot.android, release-signed with a persistent local key, minified with resource shrinking, non-debuggable, cleartext disabled.
- Debug: com.embeddablechatbot.android.debug, preserving the previous debug signing certificate.
- Android verification: 159 unit tests passed (unchanged inputs reused Gradle results); release lint passed with 0 errors and 34 warnings.
- Production APK SHA-256: 25C15EA8767C40145A6621FCCCFDBFF1CCBBEB17AFED3AD19E2FFE8C27E0FBF9.
- Debug APK SHA-256: F19E90F03C633BACBD36B7D74696A8CB6142C94143DAB8E05CE2EA799853B38A.

The release keystore and keystore.properties are gitignored and must be backed up privately. They are not included in this repository. Future production updates require the same signing key; contributors must supply their own authorized signing configuration.

The [user manual](MAIL_ASSISTANT_USER_MANUAL.pdf) covers the current app flow. Gmail is optional: verified app accounts can use the assistant and prompts without connecting a mailbox.

Google Cloud's OAuth audience was observed as External / In production on 4 December. This removes the named-test-user restriction. Google branding verification reported missing homepage ownership in Search Console and instructed waiting 24 hours after verifying ownership before retrying. Sensitive/restricted data-access verification is still pending; this release does not claim Google verification or unrestricted Gmail access.

These APKs were not retested on a physical device after the final build because ADB had no connected phone. Prior physical-device results and open coverage are documented in DEVICE_VERIFICATION.md. Fresh signup-email delivery, a complete passing expanded-device run, provider-specific optional integrations, and the approved disposable self-send/Trash test must not be reported as passed without their own evidence.
