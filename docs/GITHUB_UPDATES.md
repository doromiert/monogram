# GitHub application updates

The regular Monogram APK uses the existing update sheet, progress bar and
Android installer. Starting with 0.2.271, Monogram checks the latest stable
release from doromiert/monogram at startup and once an hour while in use. It
checks on resume when due, retries a failed check after 15 minutes and shares
one in-flight request with manual checks from Settings. Downloads stay manual.

Automatic reminders wait until the activity can accept input and the user has
finished typing. Download and installation are available immediately. To choose
Remind me later or close the sheet, the user must acknowledge that this build
is outdated and may be broken. Each new prompt starts unchecked. The same
release can prompt again after an hour or on a manual check. The acknowledgment
stays local to the dialog and has no effect on how bug reports are handled.

Desktop follows the same reminder policy for its own published releases. The
desktop Update action opens the official release page. Users of distribution
packages install updates through their package manager.

Release tags must be plain vMAJOR.MINOR.PATCH. The arm64 build selects monogram-VERSION-arm64.apk. Other architectures require equivalently named compatible assets. Draft/prerelease releases and incompatible assets are ignored. GitHub's SHA-256 asset digest is mandatory.

Downloads are bounded to the declared size (maximum 256 MiB), with HTTPS redirects restricted to GitHub's release hosts. Before installation is offered, Monogram verifies SHA-256, package name, version name, a newer Android version code and exactly the installed application's signing certificates. An APK signed with a different key is rejected. Downloads require user action; Android still asks for installation permission/confirmation. Partial downloads are cancelled rather than resumed. Completed downloads are kept for the current process and can be offered again through Settings; restart may require downloading again.

GitHub API errors are reported for manual checks. No GitHub token is needed for public releases. API reference: https://docs.github.com/en/rest/releases/releases .
