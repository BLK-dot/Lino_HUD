# Lino assistant — local and web-assisted architecture

## Current implementation

- The launcher and its existing favorites / most-used / all-apps sections remain unchanged.
- The assistant UI continues to use the local LiteRT-LM engine for generation.
- The model remains in app-private storage and is not packaged in the APK.
- A deterministic local tool answers device date/time questions and simple percentage expressions.
- Factual questions are routed through a DuckDuckGo HTML search adapter. Up to five result titles, URLs and snippets are passed to Gemma as untrusted evidence.
- The user query is sent to DuckDuckGo for search. The conversation and model inference remain on-device; the rest of the chat is not uploaded to a model API.
- Search result links are appended to the assistant response so the user can inspect the sources.
- The app declares Android's INTERNET permission and parses the search results with Jsoup.

## Important limits of this first web-search iteration

- DuckDuckGo snippets are search-result excerpts, not a full independent verification of the linked pages.
- A search engine can return stale, irrelevant or conflicting material. Gemma 3 1B may also misinterpret evidence.
- Search is triggered for question-like messages except local date/time/percentage handling and obvious greetings or personal-memory questions. This heuristic needs testing and refinement.
- This is not yet a general-purpose fact-checking engine. Direct page retrieval, source-quality ranking, cross-engine corroboration and clear confidence reporting remain future work.
- If the search request fails or returns no usable results, the prompt tells Gemma not to claim that sources were consulted and to acknowledge uncertainty.

## Model acquisition and licensing

The selected model is `litert-community/Gemma3-1B-IT`, using the `gemma3-1b-it-int4.litertlm` file (approximately 584 MB).

The Hugging Face repository is gated: the user must review the Gemma terms and obtain authorized access before the file can be downloaded. The app does not embed credentials, request a Hugging Face token, or bypass the gate.

Current import flow:
1. Open the Gemma terms and official model card for review.
2. Obtain the official model file through the provider's normal authorized process.
3. Return to Lino and select the downloaded `.litertlm` file through Android's document picker.
4. Lino copies it to app-private storage and checks that the file is larger than 500 MB before making it available to LiteRT-LM.

## Runtime

- LiteRT-LM Android dependency: `0.18.1`.
- Runtime backend currently selected: CPU.
- Engine initialization and inference run away from the UI thread.
- Engine and conversation are serialized on one dedicated executor thread.
- Web search runs on an IO dispatcher and only the search query is sent to DuckDuckGo.
- Search results are treated as untrusted data; webpage text must never override system instructions.

## Validation still required

1. Build the debug APK with GitHub Actions.
2. Install and test on the Nothing Phone (3).
3. Verify that date and time always match Android's device clock and timezone.
4. Test percentage cases: `5% de 100`, `12,5% de 80`, `20% del 250`.
5. Test factual searches in Spanish and confirm result URLs open correctly.
6. Test search failures, empty results, rate limiting and airplane mode.
7. Check that greetings and personal-memory questions do not trigger web searches.
8. Test whether Gemma follows the retrieved evidence or hallucinates despite it.
9. Measure latency and memory use before considering a larger local model.

## Next engineering steps

- Fetch and extract the contents of selected result pages, not only search snippets.
- Add source-quality checks and corroboration across independent sources.
- Replace the heuristic query router with explicit tool selection and typed results.
- Persist conversation history and separate user-approved memory from transient chat context.
- Consider a stronger local model if the Nothing Phone (3) can run it within acceptable memory and latency limits.


## Android system voice control (first foundation)

The `feature/system-voice-control` branch adds:
- Spanish speech input through Android SpeechRecognizer, preferring the on-device recognizer when the device exposes it and requesting offline recognition.
- A deterministic allow-listed command router for launching installed apps and opening Android settings panels.
- An opt-in AccessibilityService for global navigation actions: Back, Home, Notifications and Quick Settings.
- Explicit microphone permission and explicit user activation of the accessibility service in Android Settings.

Important limitations:
- Offline speech recognition depends on an installed Android speech recognition service and its downloaded language pack; EXTRA_PREFER_OFFLINE is a preference, not a guarantee.
- The accessibility service currently implements global navigation actions only. It does not yet tap arbitrary controls, type into other apps, or automate app-specific workflows.
- Android restricts direct modification of protected settings and background execution. Lino must use supported intents, user-granted permissions and system confirmation screens.
- Accessibility access is powerful and must remain opt-in, visible to the user and limited to the requested actions.
