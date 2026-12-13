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
