# Update check with the GitHub Releases API

The app asks GitHub whether a release newer than the installed one exists. If so it shows a **system notification** and a
**reminder card** on the Devices tab; tapping either opens the **Release** page on github.com (the app does not download or
install the APK itself).

## 1. API
No token is needed for a public repository:

```
GET https://api.github.com/repos/{owner}/{repo}/releases/latest
Accept: application/vnd.github+json
User-Agent: anything        (required; GitHub rejects requests without one)
```

Quick test: `curl -H "User-Agent: test" https://api.github.com/repos/OWNER/REPO/releases/latest`

Fields used: `tag_name` (version comparison), `name` (title), `html_url` (the Release page to open), `body` (notes).
`/latest` returns only the newest non-draft, non-prerelease release. Error codes: `404` = no release yet (or the repository
is private); `403/429` = the **60 requests/hour/IP** unauthenticated limit was exceeded. A private repository needs a token
(`Authorization: Bearer ...`); do not embed a token in the APK, keep the repository public.

## 2. How the app decides "newer"
The `build-apk.yml` workflow creates one release per build with the tag `build-<run number>`; that number is also the APK's
`versionCode`. The app compares the number in the tag with the installed `versionCode` (`build-58` > 57 means an update).
Tags like `v1.4` are also understood (compared with `versionName`). An unrecognised tag (e.g. `latest`) never reports an
update, which is why the fixed `latest` tag was removed from the workflow.

Note that only the tag number matters: raising `versionName` alone changes nothing. The release's number must be higher than
the `versionCode` of the APK installed on the phone.

## 3. When it checks
- In the background about once an hour (`UpdateChecker.INTERVAL_MS`), polled every 30 minutes by the app.
- Whenever the app is opened, at most every 10 minutes (`FOREGROUND_MIN_MS`).
- On demand: Settings → Updates → "Check now". The result line shows the installed version and build number and the latest
  release tag on GitHub, which makes mismatches easy to spot.

## 4. If an update is not detected
1. Press "Check now" and read the result line.
   - "The repository isn't configured": the APK was built without `GITHUB_REPOSITORY` (a local build). Add
     `wds.updateRepo=OWNER/REPO` to `gradle.properties`.
   - "no releases yet (or it's private)": make the repository public and make sure the workflow's release step ran.
   - "rate-limiting": wait; many devices on one IP share the 60/hour limit.
   - "Installed: … (build N). Latest release on GitHub: build-M" with M ≤ N: the installed APK's `versionCode` is not lower
     than the release number. This happens when the installed APK came from a different repository/workflow (run numbers
     differ per workflow and restart if a workflow is recreated) or from a local build with a higher number. Install the
     newest release APK manually once; later updates will then be detected.
   - "tagged … which the app can't compare": the newest release has a tag that isn't `build-N` or `vX.Y`. Delete it or make
     sure the newest release is the one created by the workflow.
2. Only apps built after the update checker was added (1.3) can detect updates at all.

## 5. Configuring the repository
- Builds on GitHub Actions take it from `GITHUB_REPOSITORY`; nothing to do.
- Local builds: add `wds.updateRepo=OWNER/REPO` to `gradle.properties`. Empty disables the feature.

## 6. Tapping the notification
The notification opens `html_url` with `Intent.ACTION_VIEW` (only addresses starting with `https://github.com/` are
accepted). Android 13+ needs the Notifications permission (the "unrestricted" card on the Devices tab has a button for it);
without it the in-app card still appears.
