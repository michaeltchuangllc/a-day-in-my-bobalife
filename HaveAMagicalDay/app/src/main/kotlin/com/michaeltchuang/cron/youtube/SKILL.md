---
name: youtube-vlog-verifier
description: Fetch videos from a YouTube channel (id or @handle) with the YouTube Data API v3 and verify that the vlog number spoken at the start of each video matches the number in its title. Use when asked to list channel videos, read title/duration/captions, or check "Vlog 3-680"-style numbering.
---

# YouTube video fetch + vlog number verification

Both tools live in `HaveAMagicalDay/app/src/main/kotlin/com/michaeltchuang/cron/youtube/` and run through Gradle, so no separate Kotlin install is needed.

| File | Purpose |
|---|---|
| `YouTubeVideoFetcher.kt` | Lists a channel's latest videos: title, ISO 8601 duration (plus `M:SS`), caption flag |
| `VlogNumberVerifier.kt` | Transcribes the first ~20 s of audio and compares the spoken vlog number to the title |
| `CaptionNumberVerifier.kt` | Checks available English captions against the vlog number in the title |

## 1. Prerequisites

1. **JDK 21** (Homebrew: `openjdk@21`). If Gradle cannot find it, add to `~/.gradle/gradle.properties`:
   `org.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`
2. **YouTube API key**
   - Create a project: https://console.cloud.google.com/projectselector2/apis/credentials
   - Enable *YouTube Data API v3*: https://console.cloud.google.com/apis/library/youtube.googleapis.com
   - Credentials -> Create credentials -> API key (restrict it to YouTube Data API v3).
   - Provide it **either** way (never commit it):
     - env var: `export YOUTUBE_API_KEY=...` in `~/.zshrc`
     - or `youtube.api.key=...` in `HaveAMagicalDay/local.properties` (git-ignored). Needed when running `main` from the IDE, which does not load `~/.zshrc`.
3. **For local caption downloads and the Mac GitHub Actions runner**: `brew install yt-dlp deno`.
4. **Optional: official YouTube captions API mode** (not used by the GitHub workflow): create OAuth credentials for the Google account that owns/manages the channel.
   - In Google Cloud, enable YouTube Data API v3 and configure the OAuth consent screen.
   - Create a **Web application** OAuth client and add `https://developers.google.com/oauthplayground` as an authorized redirect URI.
   - In [OAuth Playground](https://developers.google.com/oauthplayground/), open settings, enable **Use your own OAuth credentials**, and enter that client's ID and secret.
   - Request `https://www.googleapis.com/auth/youtube.force-ssl`, authorize as the channel owner, then exchange the code for tokens. Save the **refresh token**.
   - Add these repository Actions secrets: `YOUTUBE_OAUTH_CLIENT_ID`, `YOUTUBE_OAUTH_CLIENT_SECRET`, and `YOUTUBE_OAUTH_REFRESH_TOKEN`. The existing `YOUTUBE_API_KEY` secret is also required.
   - Never commit OAuth credentials or refresh tokens. OAuth Playground revokes its default refresh tokens after 24 hours; use your own client as above. Google may expire refresh tokens for OAuth apps left in Testing after 7 days, so configure the consent-screen publishing status appropriately.
5. **Only for the audio verifier**: `brew install yt-dlp ffmpeg whisper-cpp`, then download a model:
   `curl -L -o ~/.cache/whisper/ggml-large-v3-turbo-q5_0.bin https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin
   (optional extras tried in order after it: `ggml-small.en.bin`, `ggml-base.en.bin`)`
   (override with `WHISPER_MODEL`, a `:`-separated list of model files). Downloading YouTube audio may breach YouTube's terms unless it is your own channel.

## 2. Run

From `HaveAMagicalDay`:

```
./gradlew -q :app:runYoutube --args="@MichaelTChuang 10"     # list videos
./gradlew -q :app:verifyVlog --args="@MichaelTChuang 10"     # verify numbers
./gradlew -q :app:verifyVideo --args="<videoId|url> [more ids]"   # verify specific videos
./gradlew -q :app:verifyCaption --args="<videoId|url> [more ids]" # verify using captions only
./gradlew -q :app:verifyCaption --args="--latest @MichaelTChuang 8" # verify latest 8 channel videos using captions
./gradlew -q :app:verifyFile --args="\"/path/Vlog 3-680.mp4\" /path/clip.mov=3-681"   # verify local files (expected number from name or =3-681)
```

- A manual GitHub Actions workflow is available at `.github/workflows/verify-youtube-captions.yml`. It runs on the self-hosted macOS ARM64 runner labelled `youtube-captions`, checks the latest 8 videos from `@MichaelTChuang`, and uploads `caption-analysis-report.txt` as a workflow artifact. Configure the repository Actions secret `YOUTUBE_API_KEY` and keep the Mac runner online, then run **Actions -> Verify YouTube captions -> Run workflow** on `youtube-video`.
- The workflow is restricted to manual runs on `youtube-video`; do not add `pull_request` triggers to jobs on this self-hosted runner. It fails when any row is `ERROR`, while still uploading the report.
- Arguments: `<channelId|@handle> [count]`; defaults are `@MichaelTChuang` and 5.
- `-q` hides Gradle task logs. In IntelliJ, set Settings -> Build Tools -> Gradle -> *Build and run using* = IntelliJ IDEA for the same effect on the run button.
- The `runYoutube` and `verifyVlog` tasks are registered at the bottom of `app/build.gradle.kts`.

## 3. How it works

**Fetching** (about 3 API units per run, 2 per extra 50 videos):
1. `channels?part=contentDetails&forHandle=@x` (or `id=UC...`) -> uploads playlist id (`relatedPlaylists.uploads`).
2. `playlistItems?part=contentDetails&playlistId=...&maxResults<=50` (follow `nextPageToken`) -> video ids, newest first.
3. `videos?part=snippet,contentDetails&id=a,b,c` (batches of 50) ->
   - `snippet.title`
   - `contentDetails.duration` (e.g. `PT1M29S` = 1 min 29 s; `PT9S` = 9 s)
   - `contentDetails.caption` (`"true"`/`"false"`)

The YouTube API has no "has audio" field, so spoken content needs audio analysis.

**Caption-only verification**:
1. `verifyCaption` looks up video titles by ID. With `YOUTUBE_CAPTIONS_API=true`, it uses OAuth to list and download English tracks from the official YouTube captions API; without that flag, it uses `yt-dlp` to download available English manual or auto-generated subtitle tracks.
2. It reads VTT captions from the first 30 seconds and compares the vlog number with the title using the same exact-number check.
3. If no English captions are downloadable, the row is `SKIPPED`. This task does not download audio or invoke Whisper.
4. Caption availability from the API is only a hint; downloadable tracks may differ. YouTube may restrict some caption tracks, and private/account-restricted tracks may need yt-dlp authentication.

**Verifying**:
1. Title number is parsed with `Vlog\s+(\d+)\s*-\s*(\d+)`; titles without it are `SKIPPED`.
2. `yt-dlp --download-sections "*0-20" -x --audio-format wav` grabs the first 20 s.
3. `ffmpeg -ar 16000 -ac 1` converts it; `whisper-cli -m <model> -nt` transcribes it.
4. Exact match only: both the volume (3) and the full number (e.g. 680) must appear as standalone numbers in a transcript. Each model is tried in order; the first exact match wins, otherwise the row is `FAILED` with what was heard.
5. Output is a table: `Video ID | Title | Spoken | Result | Reason`, plus a Passed/Failed/Skipped/Error summary.

## 4. Known limits and tuning

- No speech-to-text is 100% exact. Some clips are still misheard (e.g. 3-698 heard as "6398") and show as `FAILED`; listen to those manually.
- JSON is read with regexes (no JSON library); adjust if more fields are needed.
- Style is enforced by ktlint: run `./gradlew :app:ktlintFormat` after edits.
