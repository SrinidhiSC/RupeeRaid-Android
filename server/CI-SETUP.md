# RupeeRaid staging releases

Build 38 introduced the in-app updater. Existing installations with build 38 or later can find **Check for updates** under Account & Settings. Earlier builds need one manual upgrade. The app also checks in the background and can post a notification when Android notifications are enabled. Downloads stay in RupeeRaid and Android asks the user to confirm installation. Android may first ask the user to allow RupeeRaid as an install source.

## Connect GitHub Actions once

In the repository, open **Settings → Environments → New environment**, name it `staging`, and restrict deployments to the `main` branch. Protect or restrict who can push to that branch because the workflow signs APKs using your existing app signing identity. [GitHub environments](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments)

| Environment variable | Value |
| --- | --- |
| `CLOUDFLARE_ACCOUNT_ID` | Account ID shown in your Cloudflare dashboard |
| `ITAD_CLIENT_ID` | Existing public ITAD OAuth client ID |
| `ITAD_PILOT_USERNAMES` | Approved ITAD usernames, comma-separated |
| `ANDROID_KEY_ALIAS` | Alias of the key that signed the existing RupeeRaid APKs |

| Environment secret | Value |
| --- | --- |
| `CLOUDFLARE_API_TOKEN` | Cloudflare API token scoped to your Workers account with Workers Scripts edit permission. Use the Workers deployment token template and restrict it to your account. |
| `ANDROID_KEYSTORE_BASE64` | Base64 of the existing RupeeRaid signing keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_PASSWORD` | Optional key password if it differs from the keystore password |

Enter credentials in GitHub's **Secrets** controls. Keep the ITAD API key in the existing Cloudflare Worker secret `ITAD_API_KEY`. It is not required in GitHub. The workflow verifies that the APK matches the current RupeeRaid signing certificate before deployment. [Cloudflare CI setup](https://developers.cloudflare.com/workers/ci-cd/external-cicd/github-actions/)

If entering the keystore from Windows, copy the Base64 directly into the clipboard using PowerShell. Substitute the file that signed your installed build. Use the clipboard only to paste into `ANDROID_KEYSTORE_BASE64`, then clear it.

```powershell
Set-Clipboard ([Convert]::ToBase64String([IO.File]::ReadAllBytes('C:/path/to/existing-keystore')))
# After pasting into the GitHub secret field
Set-Clipboard ''
```

## How deployment works

Push to `main` to run [the staging workflow](../.github/workflows/staging.yml). It tests the API Worker and Android, signs the APK, and builds a manifest containing its version code, file size, and SHA-256 checksum. It then deploys the API Worker and publishes the APK and manifest together to the dedicated Cloudflare static-assets Worker. It verifies both downloads after deployment. RupeeRaid 2.3.0 starts at build 40. CI builds start at 41, and each run advances the build number. Change `versionName` in `app/build.gradle` for a new numbered release.

The staging download endpoint serves build artifacts to RupeeRaid without requiring a GitHub release. The app checks the downloaded file's size, checksum, package name, build number, and signing certificate before opening Android's installer. The update channel publishes a single current APK. If a new build replaces the selected build before it downloads, check for updates again.
