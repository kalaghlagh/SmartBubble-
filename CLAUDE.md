# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

SmartBubble: a single-module Android app (`app/`, Kotlin, Jetpack Compose, Material 3, Room,
Moshi) for AI-assisted writing and real Office documents (DOCX, XLSX, PPTX, PDF). The UI is in
English, French and Arabic (RTL). `namespace = com.example`, `applicationId =
com.aistudio.smartbubble.prod` (do not change it or the signing setup). minSdk 24, compile/target SDK 36.
`README.md` describes user-facing behaviour; `docs/agent.md` describes the Agent layers.

## Commands

Requirements: JDK 17+, Android SDK 36 (the Gradle wrapper downloads Gradle).

```bash
./gradlew assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest             # JVM + Robolectric unit tests (app/src/test)
./gradlew testDebugUnitTest --tests "com.example.reformat.RichEditingTest"           # one class
./gradlew testDebugUnitTest --tests "com.example.reformat.RichEditingTest.codec*"    # one method
./gradlew lintDebug                     # lint errors fail CI (e.g. NewApi, ByteOrderMark)
./gradlew assembleDebugAndroidTest      # instrumented tests (app/src/androidTest)
OUT=out TEST_CLASSES=com.example.AppSmokeDeviceTest bash .github/scripts/device-tests.sh   # on a connected device/emulator
```

CI is `.github/workflows/Release-apk.yml` (manual `workflow_dispatch`; tests, emulator runs on
API 34 Pixel 6 and API 36 Nexus 5, and lint run only with input `run_tests: true` or repo variable
`RUN_UNIT_TESTS=true`). Some environments have no Android SDK, so CI is the only compiler; only push
or trigger it when the user allows. Release signing reads `KEYSTORE_PATH`, `STORE_PASSWORD`,
`KEY_PASSWORD`, `KEY_ALIAS` (CI: `KEYSTORE_BASE64` secret); never commit keystores or passwords.

The Room schema is exported to `app/schemas/` (`ksp room.schemaLocation`); the database is
`data/db/SmartBubbleDatabase.kt` (currently version 8). A version bump needs a migration, the
new schema JSON committed, and a case in `SmartBubbleMigrationTest` (it creates frozen
older-version tables with SQL written in the test and migrates them).

## Architecture (`app/src/main/java/com/example/`)

- **`MainActivity` + `ui/SmartBubbleViewModel`**: one ViewModel owns app state and wires every
  feature. Navigation is a bottom bar over `ui.AppNavTab` (Thesis, Reformatting, Chat, Library,
  Settings), not a nav graph; `setNavTab()` switches destinations. Screens live in `ui/screens`,
  shared widgets in `ui/components` (e.g. `InlineSelect`, the Stitch-style dropdown).
- **AI**: `ai/providers` (OpenAI-compatible, Anthropic, Gemini… clients; untyped JSON helper
  `ai.providers.Json`) and `ai/orchestrator` (`CentralAiOrchestrator`: every AI task goes through
  the user's default provider; streaming, stop, progress stages).
- **Agent** (`agent/`): `agent/core` is pure Kotlin (IntentAnalyzer → TaskPlanner → AgentEngine →
  ToolRegistry → ResultValidator, checkpoints in Room `agent_tasks`); `AgentService` adapts it to
  Android; `agent/routing` orders providers; `agent/files` reads/edits Office packages
  (`OoxmlReader`, `DocxCopyEditor`, `LibraryImporter`, `FileSniffer`); `agent/thesis` maps chat
  requests onto Thesis Builder. Chat shortcuts: Thesis Assistant and Create Content from Template
  set a chat workflow; Document Reformatting only navigates to the Reformatting tab.
- **Document engines** (`document/`): `docx/DocxEngine` (default package or a template file used
  as the base), `pdf/PdfEngine` + `PdfProfileRenderer` (Android `PdfDocument`/`StaticLayout`,
  explicit paragraph direction via `PdfTextDirection`), `pptx`, `xlsx`. Templates are profiles
  (`template/domain/TemplateProfile`) measured by `template/docx/DocxTemplateAnalyzer` and
  `template/pdf/PdfTemplateAnalyzer`.
- **Templates and Library**: templates are `TemplateEntity` rows plus files; `library/LibraryTemplateRepository`
  is the single source used by Thesis Builder, Agent Chat and Reformatting (shown in the Library
  screen's Templates tab). Library documents are `DocumentEntity` rows; files go under
  `filesDir/generated_docs`.
- **Extraction / OCR** (`extraction/`, `ocr/`): `DocumentExtractionEngine` reads the PDF text
  layer (pure-Kotlin PDF reader in `template/pdf`) and runs PaddleOCR (ONNX Runtime, models in
  `assets/paddleocr`) for scans and photos. OCR only runs on devices, not in Robolectric.
- **Thesis Builder** (`thesis/`): model/codec, pure core ops (structure, diff, TOC), Room
  repository with revisions and proposals, DOCX/PDF exporters, Compose screens; `ThesisController`.
- **Reformatting workspace** (`reformat/`): `ReformatController` (import via SAF, private source
  copy checked by SHA-256, state persisted to `filesDir/reformat/workspace.json` under a lock,
  undo/redo, create PDF/DOCX, read-back checks, save to Library once). The document is a
  `RichDoc` (`RichText.kt`: paragraphs of formatted runs, tables, breaks; formatting is data,
  never markup in the text). `RichEditing` holds the pure editing ops; `RichDocx` reads/writes
  WordprocessingML (Keep Source Formatting edits changed paragraphs in place; templates get the
  whole body); `RichPdf` draws with Android spans. UI: `ui/screens/ReformatScreen.kt`,
  `RichEditorUi.kt` (native text fields + `VisualTransformation`, toolbar).
- **Offline formatting** (`offline/`), **Smart Templates** (`smarttemplates/`), `diagnostics/`,
  `core/storage` (`DocumentFileNames`).

## Conventions and pitfalls

- Every user-visible string goes in `res/values`, `values-fr` and `values-ar`; layouts must work
  at 320dp, in landscape and at font scale 2 (tests cover this with Robolectric qualifiers).
- Arabic: never reverse or reorder strings; set paragraph direction (Compose `TextDirection`,
  `StaticLayout.setTextDirection`, Word `w:bidi` / run `w:rtl`). Write non-ASCII char literals as
  `'\uXXXX'` escapes: a literal U+FEFF fails lint (ByteOrderMark).
- WordprocessingML child order matters (`rPr`/`pPr` schema order); insert properties in order
  (see `RichDocx.RPR_ORDER` / `PPR_ORDER`, `DocxCopyEditor`). Paragraph indexes are all `w:p`
  in `word/document.xml` in document order (`OoxmlReader.bodyParagraphs`), table cells included.
- JVM regex `(?i)` is ASCII-only (no UNICODE_CASE); list accented capitals explicitly.
- Robolectric tests use `@GraphicsMode(NATIVE)`; Android PDF drawing can fail there, so PDF
  export tests skip with `Assume` when it does. Use `waitForIdle()` before asserting recomposed UI;
  `performScrollTo` needs a scroll container; touch targets are at least 48dp.
- Tests build real OOXML packages in code (`agent/OfficeFilesTest.docx/p`) and PDFs with
  `template/pdf/TestPdf`; Room tests use an in-memory database.
