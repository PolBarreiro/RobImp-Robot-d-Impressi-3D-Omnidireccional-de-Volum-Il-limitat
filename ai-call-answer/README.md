# AI Call Answer

An Android app that picks up incoming calls with a small on-device language model,
asks the caller who they are and what they want, hangs up, and pushes you a
notification with the answer.

The APK contains **no model weights**. The model is downloaded once, by you, after
install — which is what keeps the Play Store artifact in the low single-digit
megabytes instead of half a gigabyte.

## The three answering modes

| Mode | Behaviour |
|---|---|
| **Every call** | Anything that comes in is answered by the assistant. |
| **Everyone except my contacts** | Saved contacts ring through to you normally. Everyone else is screened. |
| **Suspected spam only** | Unknown numbers get a fast web search first. Only numbers the web reports as nuisance calls are answered; everything else rings through. |

There is also an **Off** setting, so you can stop the assistant without
uninstalling it.

In every mode a saved contact is never treated as spam, and any lookup that is slow
or fails is treated as "not spam". Letting an unknown call ring is a much smaller
mistake than having a robot answer your doctor.

## The model

Two options, both Google's Gemma family, converted to the `.task` bundle that
MediaPipe's LLM Inference runtime loads:

- **Gemma 3 270M Instruct** (~300 MB) — Google's smallest instruction-tuned model
  and the default. Plenty for "who is calling and why".
- **Gemma 3 1B Instruct** (~555 MB) — better conversation, roughly double the
  download.

Once downloaded, everything runs on the phone. No call audio, transcript, or
summary leaves the device. The only network traffic the app makes is the one-time
model download and, in spam mode, a search on the caller's number.

### Downloading it

Gemma is free to use but published under Google's Gemma Terms of Use, so the host
puts the file behind a licence click. In the app:

1. Pick a model and tap **Model page**. Accept the terms on the page that opens.
2. Come back and tap **Download**.

If the host has renamed the file, paste the current `.task` link into the download
field — it is editable for exactly that reason. If it asks for credentials, paste an
access token into the field below it. If direct download is blocked entirely,
download the `.task` on a computer, copy it to the phone, and use **Import a .task
file instead**.

A download that finishes suspiciously small is rejected rather than installed — that
is almost always a licence page rather than a model.

## Building

Open `ai-call-answer/` in Android Studio (Ladybug or newer) and run, or:

```
./gradlew :app:assembleRelease
```

Requires JDK 17 and the Android SDK for API 35. `minSdk` is 26; call screening uses
the API 29+ path when available.

There is no Gradle wrapper JAR in the repo. Either open the project in Android
Studio, which supplies one, or run `gradle wrapper` once with a local Gradle 8.11+.

For Play Store upload, sign an `:app:bundleRelease` with your own key — no signing
config is committed here.

## Permissions, and why each is needed

| Permission | Why |
|---|---|
| `ANSWER_PHONE_CALLS` | Picking up and hanging up. |
| `READ_PHONE_STATE` | Noticing an incoming call and when it ends. |
| `RECORD_AUDIO` | Hearing the caller. |
| `READ_CONTACTS` | The "except my contacts" mode. |
| `INTERNET` | The model download and the spam lookup. |
| `POST_NOTIFICATIONS` | The notification that is the whole point. |

Optionally, grant the app the **call screening role** from the home screen. With it,
Android hands the app each incoming call *before* the phone rings, which gives the
spam lookup time to finish. Without it, the app falls back to reacting once the
phone is already ringing.

## What this cannot do, and why

This is the part worth reading before you ship it.

**Stock Android does not let an ordinary app touch call audio.** Injecting audio
into the cellular uplink, or tapping the downlink, is reserved for the platform
dialer. `MediaRecorder.AudioSource.VOICE_CALL` has been closed to third-party apps
since Android 10.

So the app does the only thing available to it: it answers the call, routes it to
the **loudspeaker**, speaks the model's replies out loud, and listens through the
microphone. The caller hears the assistant through the handset's own acoustic path,
and the recogniser hears the caller through the speaker. That works, but:

- It is **noticeably worse in a noisy room**, and the phone will be audible to
  anyone nearby while a call is being handled.
- Quality varies by handset. Some OEMs suppress the speaker path during a call more
  aggressively than others.
- Echo cancellation is doing real work here; expect the occasional turn where the
  assistant hears itself.

If you want a clean digital audio path you need the app to be the **default dialer**
with its own `InCallService` and self-managed connections, which is a much larger
change and makes it the phone app for every call, not just screened ones. That
tradeoff seemed wrong for a screening tool, so it is not what is built here.

Two more platform notes:

- **Android 12+ restricts starting a foreground service from the background.** In
  practice this means you should exempt the app from battery optimisation
  (Settings → Apps → AI Call Answer → Battery → Unrestricted), or the answering
  service can be refused when a call arrives with the app closed. The code handles
  the refusal without crashing, but the call will not be answered.
- **Speech recognition** uses the system recogniser and prefers its offline model
  where one is installed. If no recogniser is available, the assistant still answers
  and closes politely, and the notification says the caller was not transcribed.

If the model is missing or fails to load, the app falls back to a short scripted
exchange rather than sitting silent on an open line.

## Spam lookup

By default the lookup is a plain web search on the number, scored against nuisance
call markers and the reverse-lookup sites that surface for reported numbers. It is
capped at 2.5 seconds and cached for a week per number.

Scraping a search engine is fragile and against most search providers' terms at any
volume. For anything beyond personal use, add **Google Programmable Search** API
credentials in the app's advanced section — the lookup then uses the supported JSON
API instead.

## Legal

Recording or transcribing a call without consent is regulated, and in many
jurisdictions (including much of the EU and several US states) requires the consent
of both parties. The default greeting states that the caller has reached an
automated assistant, which is deliberate. Check your local rules before changing it,
and before publishing this anywhere.

Gemma models are governed by the [Gemma Terms of
Use](https://ai.google.dev/gemma/terms). The app links to the model page rather than
redistributing weights.
