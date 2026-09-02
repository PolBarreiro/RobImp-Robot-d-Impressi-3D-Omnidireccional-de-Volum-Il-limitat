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
| **Suspected spam only** | Unknown numbers are checked against public spam lists held on the phone. Only reported nuisance numbers are answered; everything else rings through. |

There is also an **Off** setting, so you can stop the assistant without
uninstalling it.

In every mode a saved contact is never treated as spam, and a number that is not on
a list rings through. If no list has been downloaded yet, spam mode answers nothing
at all rather than guessing. Letting an unknown call ring is a much smaller mistake
than having a robot answer your doctor.

## Taking control mid-call

The assistant always uses the loudspeaker — that is the only audio path an
ordinary app can reach. What you get instead of an on/off switch is a way to step
in while the call is happening.

For as long as the assistant is on a call, an ongoing notification carries two
buttons. It is marked public and posted immediately, so it appears on the lock
screen the moment the assistant picks up, and neither button asks you to unlock
first — by the time you have, the caller has hung up.

| Button | What happens |
|---|---|
| **Speak** | The assistant stops mid-sentence and the call becomes an ordinary one, already connected, for you to take. It is never hung up. |
| **Silence** | The speaker drops to the quietest setting the assistant can still work at, and it carries on. |
| *(nothing)* | The assistant handles the call at normal volume and tells you who it was afterwards. Doing nothing needs no button. |

**Speak** leaves the speaker on rather than switching to the earpiece. Yanking the
route across mid-call would cut the caller off from wherever the phone happens to
be sitting; switching to the earpiece is one tap in your phone's own call screen.
A call you took this way is logged as yours and gets no summary notification — you
were there.

### How quiet is quiet

There is a floor, and it is not a conservative guess: turning the speaker down
quietens **both halves** of the conversation at once. The caller hears less of the
assistant, and the microphone hears less of the caller. At zero, neither works, so
the quiet setting is the lowest level the conversation survives rather than the
lowest the hardware allows.

In practice that means a percentage of the phone's own call-volume range —
handsets expose anywhere from five steps to fifteen, so a fixed number would mean
something different on each. The default is 30%, adjustable in the app, and the
result is clamped so it can never reach zero or drop below whatever the platform
reports as its own minimum for the call stream.

Where that floor actually sits depends on your handset's speaker and microphone,
which no amount of arithmetic can know in advance. Make one test call after
changing it.

You can also set **Quiet** as the starting volume for every screened call, if you
would rather not reach for the button each time.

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
| `INTERNET` | The model download and the daily spam list refresh. |
| `POST_NOTIFICATIONS` | The result notification, and the Speak / Silence controls during a call. |

Optionally, grant the app the **call screening role** from the home screen. With it,
Android hands the app each incoming call *before* the phone rings, so the decision
is made without racing the ringer. Without it, the app falls back to reacting once
the phone is already ringing, which works but leaves less room.

## What this cannot do, and why

This is the part worth reading before you ship it.

**Stock Android does not let an ordinary app touch call audio.** Injecting audio
into the cellular uplink, or tapping the downlink, is reserved for the platform
dialer. `MediaRecorder.AudioSource.VOICE_CALL` has been closed to third-party apps
since Android 10.

So the app does the only thing available to it: it answers the call, routes it to
the **loudspeaker**, speaks the model's replies out loud, and
listens through the microphone. The caller hears the assistant through the
handset's own acoustic path, and the recogniser hears the caller through the
speaker. That works, but:

- It is **noticeably worse in a noisy room**, and the phone will be audible to
  anyone nearby while a call is being handled.
- Quality varies by handset. Some OEMs suppress the speaker path during a call more
  aggressively than others.
- Echo cancellation is doing real work here; expect the occasional turn where the
  assistant hears itself.

This is also why there is no true silent mode. Taking the loudspeaker away would
keep your room quiet, but it removes the path the whole design runs on: the caller
would stop hearing the assistant and the recogniser would stop hearing the caller.
That is not a quieter screening call, it is an open line with nobody on it. Turning
the volume down is as far as this can honestly go.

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

## Spam lists

Spam mode works from public lists of reported numbers, downloaded to the phone at
most once a day and checked entirely offline afterwards. Nothing about a call
leaves the device: the app downloads whole lists rather than asking anyone about a
specific number.

| List | Coverage | Licence | Key needed |
|---|---|---|---|
| [`mv12star/lista-telefonos-spam`](https://github.com/mv12star/lista-telefonos-spam) | Spain, ~20,000 numbers, rebuilt daily | Unlicense (public domain) | No |
| [`Oros42/phone-blacklist`](https://github.com/Oros42/phone-blacklist) | Crowdsourced, several countries, small | Unlicense (public domain) | No |
| [FTC Do Not Call reports](https://www.ftc.gov/developer/api/v0/endpoints/do-not-call-dnc-reported-calls-data-api) | United States, every number reported to the FTC | US Government public domain | Yes — a free [api.data.gov](https://api.data.gov/signup/) key |

Each list can be switched on or off individually. Numbers are stored as a sorted
array of nine-digit keys — about 160 KB for twenty thousand numbers — and a lookup
is a binary search, so it costs nothing while the phone is ringing.

Comparing the last nine digits is what lets a call arriving as `+34600123456` match
a list entry written `600123456`. Two numbers in different countries can in
principle collide on those nine digits. The consequence of a collision is that the
assistant answers a call that would otherwise have rung — which is the mode's whole
purpose — so it is a fair trade for matching across formats.

Coverage outside Spain and the US is thin, because free, openly licensed,
machine-readable spam lists are genuinely rare. If you know a better list for your
country, it is a URL in the app's settings, not a code change.

This replaced an earlier design that searched the web per call. That version was
slower at the worst possible moment, broke whenever a results page changed, and
quietly told a search engine every number that rang you.

## Legal

Recording or transcribing a call without consent is regulated, and in many
jurisdictions (including much of the EU and several US states) requires the consent
of both parties. The default greeting states that the caller has reached an
automated assistant, which is deliberate. Check your local rules before changing it,
and before publishing this anywhere.

Gemma models are governed by the [Gemma Terms of
Use](https://ai.google.dev/gemma/terms). The app links to the model page rather than
redistributing weights.
