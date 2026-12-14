# Academic Intelligence 2.0 • implementation log

Working branch: `feature/academic-intelligence-2`. Base: `feature/research-brain` at
`9b9e26ea70d9e618f2daf2f1833cc49b14f35759`. Main at inspection: `e8081098ee19698ce588f772c16eb0f4906f0b6c`.

[Release APK #126](https://github.com/kalaghlagh/SmartBubble-/actions/runs/49080221355)
succeeded at the base commit. GitHub job 150973317954 confirms unit tests, the two device
suites, lint, debug verification, release build, signature verification and upload.
The reports, screenshots, schemas, debug and signed artifacts are listed by the API.
Cloud access to the log redirect and artifact storage returned 403. Reported 75 and 17
device passes require independent count verification. The default CI dispatch skips tests,
so use `run_tests=true`. Never print credentials or signed download URLs.

## Architecture map

Single app module. MainActivity hosts five tabs. SmartBubbleViewModel owns navigation,
chat state, voice, import, extraction and provider wiring. AgentService owns priority
routing and tool execution. The old chat dispatch can also reach document creation through
the orchestrator, slash commands, file choices, voice, persisted checkpoints and thesis mode.
Library uses Room documents and a shared template repository. Room v8 migrations are
explicit. Research Brain has Discovery, session persistence, transfer and approval in the
thesis workspace. Retain the extraction, OOXML, PaddleOCR, export and review paths.

## Acceptance checklist

- [x] 0 Audit, baseline and local reproduction
- [ ] 1 Academic-only dispatch, modes, consent, recovery and isolation tests
- [ ] 2 Subjects, memberships, document lifecycle and Room migration
- [ ] 3 Multilingual extraction, FTS, graph, evidence and versioning
- [ ] 4 Bounded reasoning, units and supported expressions
- [ ] 5 Lessons, summaries and adaptive strategies
- [ ] 6 Validated question families, exams, novelty and grading
- [ ] 7 Persistent attempts, mastery and spaced review
- [ ] 8 Controlled provider enhancement and enrichment
- [ ] 9 Agent and interactive academic UI, process restoration
- [ ] 10 Research Brain evidence tools and outline
- [ ] 11 Profiles, external sharing, optional bubble and lecture workflows
- [ ] 12 Teaching Studio, Data Lab and resumable Autopilot
- [ ] 13 Security, performance, regression, localization and accessibility checks
- [ ] 14 CI, release verification, screenshots, documentation and final evidence

## Validation journal

* Local baseline, JDK 21, SDK 36.1, Gradle testDebugUnitTest. 72 suites, 685 passed,
  7 skipped, 0 errors. No local KVM emulator. Device counts above are from the operator.
* Phase 1. Replaced executable chat routing with read-only source access, retained history,
  added explicit per-turn consent and on-device recognition, and redirected thesis editing to
  its own workspace. AcademicAgentTest and ExampleRobolectricTest passed. Additional isolation
  tests for subsequent integrations and device validation are pending.

### Integration checkpoint

* Branch `feature/academic-intelligence-2`. The first push was `ca6702b11c06ab97ffb960480dc89ad308ef2d42`.
  [Run 127](https://github.com/kalaghlagh/SmartBubble-/actions/runs/49121602506) finished red.
  Debug, unit, Android 16 and lint steps succeeded. API 34 reported a failing test.
  No signed release. The legacy job exposes no failing method via Checks. Current and previous
  failed device reports will be summarized by the workflow using class and method names only.
* Phase 2–4. Room 9 adds subject links, fact provenance, FTS4, exposures, activity records
  and dependencies. Production v8 upgrade, subject isolation, document updates, detachment and
  cascading deletion passed in Robolectric. Only explicit edges support bounded traversal.
  Conversion and equation support is limited to the allowlist in Reasoning.kt.
* Phase 5–8. Extractive composition, procedural assessment, beta posterior, SM-2 intervals
  and manual review of verbatim provider span proposals are connected. No automated essay grading,
  no downloaded rules. A seeded 17-fact JVM fixture generated 2,000 attempts, 117 accepted,
  1,883 rejected including 401 exact or normalized and 62 semantic duplicates, in 25 ms.
  Objective counts were 31 recall, 13 understanding and 73 application. No higher-order claims.
  Family counts were GAP 3, MATCH_RELATION 1, IDENTIFY 8, BOOLEAN 10, CORRECT 1, SHORT 2,
  NUMERICAL 30, DETECT 7, REVERSE 2, CLASSIFY 2, FORMULA 29, CARD 2, MATCH_DEFINITION 4,
  MULTI 12, ORDER 1, COMPARE 1, CONVERT 2. Separate focused tests exercised all 20 renderers.
  This small synthetic fixture does not establish real-world educational validity.
* Phase 9–10. Library study panels, resumable exams, subject context, outline edits, undo/redo,
  numbering, saved expansion and local evidence comparison are integrated. First local integration
  built both debug APKs. Of 708 JVM tests, 700 passed, 7 skipped and 1 failed. The outline title
  had absorbed its number in a single text node. Split the two nodes and rerun the unmodified test.
* Remaining work includes phone integration, teaching, research data analysis, bounded plans,
  full regression checks, CI diagnosis and release evidence. Physical phone validation is pending.
* The unchanged three-test Research Brain suite then passed, as did the new academic tests,
  including close/reopen across an exam and offline transport isolation. The device APK compiled.
  Local lint crashed inside the Kotlin analysis framework while the working tree was being edited.
  Re-run against a stable tree with stack traces. No checks or detectors disabled.

### Resume checkpoint from fcae3b2

The GitHub job logs confirm #126 passed 685 JVM tests with seven existing skips and
75/17 emulator tests. The remote academic branch already had two commits. #127 and
#128 both observed template seeding as if it were successful import. #128 also saw
a missing subject action on a compact display and an intermittent clipboard failure.
Use fresh Room flows and identify each new import, scroll subject into view, wait
for the destination, and require stable app focus before real clipboard taps.
Next steps in sequence are integration checks for phases 1–10, completing 11–12,
followed by stable-tree regression and performance checks then CI with run_tests=true.

### Integrated branch checkpoint

The checklist below supersedes the earlier work log. A check indicates an integrated
increment tested locally for the scope described in [the release notes](academic-intelligence.md).
It does not establish physical phone or production validation.

- [x] 0–4. Verified baseline counts in GitHub logs. Read-only dispatch, transport isolation,
  Room upgrades, source invalidation, extraction and bounded reasoning tested.
- [x] 5–7. Extractive study, supported question families, scheduled review and exam resumption.
- [ ] 8. Tested schema and consent gates. Live provider tests and broad cloud proposals remain outside verified scope.
- [ ] 9–10. Study and evidence UI integrated. Focused Research Brain tests passed.
  Awaiting compact phone results. No general semantic conflict detector.
- [ ] 11. Role preferences, reviewed sharing, conversation bubble, recording, playback,
  reviewed notes and on-device dictation integrated. Hardware and system UI checks pending.
- [x] 12. Local plans, teaching handouts and dataset calculations integrated.
  Tests include stale checkpoint rejection, Room reopen and deletion, CSV and XLSX.
- [ ] 13–14. Full regression, device tests, release signing and artifact checks pending.

The focused local run used JDK 21, Gradle 9.3.1 and SDK 36.1. Test and device APK
compilation plus academic tests passed. One 300-fact synthetic Robolectric sample
took 85.29 ms for extraction and indexing, 46.78 ms for lookup, 13.27 ms for a lesson
and 94.15 ms for a teaching draft. Cancelling queued generation took 5.92 ms.
The database with WAL and shared memory occupied 887,600 bytes at sampling.
These timings are single observations in a shared two-CPU container and include
test framework overhead. No physical-device, cold-start or peak-heap figures inferred.

Current corrective commits include 9fc3e95 for emulator synchronization, 37d65b4 for
integrated subject tools, nonoverlapping subject controls and ambiguity checks, and
493c1ef for artifact verification. The next action is to inspect the full regression
outputs and the manual development-branch run with all tests enabled. Verify signed
artifacts, signatures and identity before release. Keep main and Research Brain intact.

### First integration run and phone checklist

Pushed f73c5bc to the academic branch and dispatched [run 129](https://github.com/kalaghlagh/SmartBubble-/actions/runs/49168921185) with tests enabled.
Local debug, test APK, unit/Robolectric and lint tasks succeeded in 10m 23s.
81 suites had 715 cases, 708 passed, 7 previously skipped, zero failures and errors.
All five named Reformatting cases passed. Lint had 0 errors and 383 warnings.
The local debug APK verified with APK signature scheme v2. No local KVM device.
The next local run includes the Agent Core plan adapter, subject context isolation,
structured exercise feedback, two-edge ordering, trilingual workload and device
exam resumption checks. Recheck both CI suites before considering release.

Physical Samsung Galaxy S22 acceptance (pending)

- [ ] Check installed version and certificate. Upgrade the signed previous build without clearing data. Confirm templates, thesis sections, document spacing, Library attachments and archived conversations.
- [ ] Try English, French and Arabic with mixed scripts, large font, landscape, both navigation modes, visible keyboard, system theme, light and dark. Verify one selected tab and accessible actions.
- [ ] In airplane mode, index a scanned PDF, notes and DOCX. Check citations, flashcards, review, missing evidence, isolation, subject archive and removal, and that legacy text commands cannot modify files.
- [ ] Run timed practice and an examination. Kill and reopen the app, submit, inspect grades and scheduled review, reset history and verify another subject is intact.
- [ ] Allow and deny provider requests and microphone permission. Verify provider fallback, stopping, backgrounding, an unavailable language pack and notification bubble settings. Share text, images and documents from other apps.
- [ ] Try a recording and transcript. Check teaching exports with and without keys. Compare paired statistics with a known CSV and XLSX. Pause, resume and cancel a plan.
- [ ] Verify Research Brain DOI lookups, outline undo and transfer previews. Verify Arabic DOCX and PDF, mixed line spacing, table and clipboard operations and landscape editing.

### Local release candidate 5a05db6

Gradle 9.3.1 with JDK 21 and SDK 36.1 completed assembleDebug,
assembleDebugAndroidTest, testDebugUnitTest and lintDebug in 11m 36s. There were
82 suites and 719 cases, 712 passed, 7 skipped, no failures or errors, including
26 academic tests passed. All five Reformatting checks passed. Lint reported
0 errors, 357 warnings. Debug APK verified under v2, 129,491,951 bytes with
SHA-256 d7a7233030c24079ea48f65d037e5251c3f2415f81c97b16027ab0bbbb11a880.
The CI builds embed a different version identifier. Do not compare the local
debug checksum to those artifacts.

Single-run measurements on a shared Linux build VM with 8 GiB cgroup memory
and two CPUs follow. They include test framework costs.

| Workload | Observed |
|---|---|
| 300 facts, extraction and Room replacement | 110.46 ms |
| FTS search | 13.68 ms |
| Eight-excerpt lesson | 54.17 ms |
| Teaching draft with 12 requested questions | 154.42 ms |
| Queued cancellation and join | 1.28 ms |
| Database including WAL and shared memory | 904,080 bytes, growth 516,984 bytes |
| 2,000 candidates, 17 facts, seed 126 | 201 ms, 117 accepted, 1,883 rejected, 401 exact or normalized duplicates, 62 semantic duplicates |
| 4,000 candidates, 35 facts, three languages, seed 51 | 515 ms, 219 accepted, 3,781 rejected, 880 exact or normalized duplicates, 215 semantic duplicates, 60 selected |
| Sum of JVM heap pool peaks during the trilingual run | 294,125,568 bytes, an upper bound including unrelated JVM allocations |

The latter fixture covered all 35 facts. Accepted objectives were 76 recall, 71
application and 72 understanding. Families were identification 23, numerical 29,
short 20, card 1, choice 1, gap 2, boolean 25, definition matching 49, correction 1,
detection 22, conversion 6, reverse 2, formula 26, comparison 1, order 1 and multistep 10.
No other families survived this particular sample. Separate tests exercise all
families and the two-step analysis rule. A rejected candidate may simply lack the
required fact type. Counts do not constitute a learning effectiveness study.

The next action is to inspect the workflow for the commit containing this log,
including both emulator reports, launch times, signed artifact metadata and
checksums. The first run reached Android 16 after API 34 passed. No local
emulator or physical phone results are included in the counts above.
