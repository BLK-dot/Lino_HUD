# Lino assistant — local integration

## Current implementation

- The launcher remains the home screen and its existing app sections are unchanged.
- The "ASISTENTE PERSONAL" panel opens a dedicated Compose conversation activity.
- The conversation screen contains a message list, text composer, send action, loading feedback and runtime error feedback.
- Conversation messages currently live in memory only; persistence is intentionally deferred.
- The UI communicates with `LocalAssistantEngine`, which uses LiteRT-LM and keeps model inference on the device.

## Model acquisition and licensing

The selected model is `litert-community/Gemma3-1B-IT`, using the `gemma3-1b-it-int4.litertlm` file (approximately 584 MB).

The Hugging Face repository is gated: the user must review the Gemma terms and obtain authorized access before the file can be downloaded. The app does not embed credentials, request a Hugging Face token, or bypass the gate.

Current import flow:
1. Open the Gemma terms and official model card for review.
2. An appropriately authorized adult/user obtains the official model file through the provider's normal access process.
3. Return to Lino and select the downloaded `.litertlm` file through Android's document picker.
4. Lino copies it to app-private storage and checks that the file is larger than 500 MB before making it available to LiteRT-LM.

The model is not bundled in the APK. The current import check is a size sanity check, not a cryptographic checksum; LiteRT-LM initialization is the next format/runtime validation.

## Runtime

- LiteRT-LM Android dependency: `0.18.1`.
- Runtime backend currently selected: CPU for the broadest initial device compatibility.
- Engine initialization and inference run away from the UI thread.
- Engine and conversation are serialized on one dedicated executor thread.
- No chat prompt is sent to a remote service by this implementation.

## Deliberately deferred

- Automatic authenticated downloads. The model repository is gated; embedding account tokens or asking users to paste credentials into the APK would be an unsafe design.
- Conversation persistence and backup.
- Voice input/output.
- GPU/NPU backend tuning and device-specific performance validation.
- Strong model-file integrity verification using a published SHA-256 value.
- Production lifecycle hardening and memory-pressure testing on the Nothing Phone (3).

## Test plan

1. Confirm the launcher still opens and the greeting still follows local device time.
2. Open the assistant panel and verify navigation to the conversation activity.
3. Import the authorized official model file and confirm progress and storage handling.
4. Initialize LiteRT-LM and verify a short Spanish exchange with airplane mode enabled.
5. Exercise cancellation, repeated sends, activity recreation and low-storage/error paths.
6. Measure peak memory and response latency on the Nothing Phone (3) before deciding whether to enable GPU/NPU.
