# Academic Intelligence 2.1 checkpoint

Base 30c9191, successful runs 129 and 130. Clean branch at inspection.
No sondages.pdf in workspace. Use original trilingual fixtures, never infer quality from excerpt totals.

- [x] Trace 2.0. StudyWorkspace directly invokes Learning.compose and Assessment.compose regardless of intelligence mode. Teaching and plans also call these local functions. Coaching and enrichment only run after a lesson exists. Chat intent handling loses the requested count and topic. The FTS path is separate. Old knowledge relies on narrow sentence patterns. MC requires at least two same-language same-relation peers and unique incoming and outgoing edges. Old whole-subject cap preceded page filtering. Exposure history further reduces yield. Partial exams started without review. One global indexing ID did not encode a subject, phase or failure.
- [ ] Route scoped learning and assessment through consent and sequential providers.
- [ ] Refine extraction, scope and generation, test sparse and rich materials.
- [ ] Simplify Agent, subject materials and study surfaces.
- [ ] Run regression suites, benchmark, verify CI and releases.

## Execution map and release notes

The 2.1 branch extends 2.0 and keeps the five destinations, Midnight Indigo theme, launcher, Room schema and signing workflow. No dependency or schema change. The original S22 PDF was unavailable. The fixture is independently written French material, not a reconstruction of that paper.

1. Agent suggestions open the existing subject workspace. StudyRequest recognizes bounded requests including question counts, topic and chapters. Unsupported requests stay in the normal conversation flow. Confirm the displayed scope, especially for ambiguous chapter names.
2. Library → Subjects shows the material list, add sheet, per-document menu, index phase and study cards. Reindex existing materials to apply updated extraction. The version prefix ensures unchanged text can receive the new rules. Page locators use sourcePage plus one. The knowledge pass normalizes line wrapping, French terminology and repeated page furniture. Index caps remain 300,000 characters and 1,500 entries per material. Partial coverage may omit later pages. Readiness does not promise a number of questions.
3. StudyWorkspace filters memberships, locators and topics before generation. Explicit pages are selected by Room in bounded batches. Broader scopes sample up to 6,000 rows across documents. Learning allocates anchors across longer materials before filling ranked positions. Review quotations and page labels beside generated text. Weakness and scheduled review use existing exposure history.
4. StudyPlanner coordinates local generation, bounded recovery and optional provider batches. A per-activity permission prompt precedes transmission. StudyPlanner uses AgentService.newRoutingSession and RoutedAiClient with existing keys, connection settings, model order and retry policy. No new scientific service. Activity diagnostics are counts and timing only. The lecture recorder, local statistics and fixed Autopilot plans remain local. Teaching Studio uses the same question path, its lesson handout remains extractive.
5. Hybrid assessment preserves local questions and tries authorized providers for shortfalls. Online requests cloud questions for supported types even with enough local evidence. Local assessment supports all existing families. Cloud question support deliberately covers literal choice, short answer, gap and card reconstruction at recall level. A returned object must bind a numbered excerpt, exact answer span, explanation, objective, difficulty, concept and options. The validator checks that restoring the answer reconstructs the original text. This works even for passages with no parsed relationship. Unsupported families, higher levels and due review stay local. A returned choice is verified against the wording, not scientific consensus. Open responses are never graded by this parser.
6. Requests have up to eight question batches of eight candidates or two attempts at a lesson. Each receives at most 24 excerpts of 700 characters and the topic. Teaching and study use only selected evidence. Lessons use a bounded selection of key passages. Source references and a lexical relevance check reduce risk but do not prove entailment. No answer or proposal is promoted to a fact. No cloud output triggers tools. When the model fails, learners retain supported local work. Hybrid learners can ask for deeper explanations explicitly.
7. A partial preview precedes exam creation. Only starting the exam creates persistent exposures. Results support revisiting mistakes. Advanced options include time, custom counts and multi-family selection. Device screenshots are collected under screenshots-thesis-device in the two CI device archives.

### Verification journal

The first local full run found one regression in everyFamilyValidAndSeeded. The line merger consumed lowercase equations. Protecting formula delimiters and adding an explicit unit-plus-formulas case preserves the original assertion. Offline generation and deterministic fake cloud cases are in RefinementTest. No production AI credentials or private teaching material are used in those tests. Live provider behavior, physical S22 performance and semantic assessment quality require human verification.

### S22 acceptance checklist

- Upgrade the previous signed build using the same package and signer. Verify Library, old exams and chat history, research outlines, templates and document exports.
- In French, reindex sondages.pdf. Inspect the per-document counts. Choose specific pages 1–3, ten questions, multiple choice, practice, 30 minutes. Inspect each answer and its cited page. A shortfall must offer a smaller set or a scope change.
- Repeat with airplane mode, with a valid provider and with an invalid key. Decline consent and confirm local behavior. Cancel a request and check that the next run has fresh progress.
- Rotate during practice, restore a timed exam, review mistakes and try a subsequent assessment. Verify Arabic RTL and English with large text, both themes, both navigation modes and keyboard open.
- Verify microphone, attachments, recording stop, shared files, teaching export with answer keys off, and unchanged Thesis and Reformatting workflows.

### Measured local release candidate

- [x] Scoped generation, extraction, recovery and initial UI integrated. Consent and transport simulations passed. Provider behavior on a live account remains unverified.
- [x] Local build and quality checks. Gradle 9.3.1, JDK 21, SDK 36.1, shared Linux VM. Debug, instrumented APK, JVM/Robolectric and lint succeeded in 9m 19s. 715 passed including 29 academic tests, 7 prior skips, no failures. Lint 0 errors, 342 warnings. Local debug v2 signature verified.
- [ ] Inspect the workflow matching the branch head for final artifact, device, signing and checksum evidence. No KVM available locally.

Single observed JVM runs, not S22 timings. French pages 1–3 yielded 16 structured rows and concepts in 15.69 ms. Ten requested multiple-choice items took 164 ms, 13 candidates accepted from 1,200 attempts (1.08%), 962 duplicate rejections (80.17%), no network requests. Three available definitions returned three items. A different synthetic document with 441 excerpts but only one definition in the first three pages correctly returned zero choices. This distinguishes scope from whole-document count.

Smart Mix produced 20 and 30 questions. The 3,000-attempt pass accepted 132 (4.4%), rejected 782 exact and 251 semantic repeats, and covered 16 sources of evidence across 11 families. Objectives comprised 43 recall, 2 application and 87 understanding. Definition matching comprised 74 candidates, so combinatorial variety should not be confused with an equal number of new concepts. The trilingual fixture accepted 219 of 4,000 in 407 ms, 880 exact and 215 semantic repeats, covering 35 facts. JVM pool peak sum was 59,737,424 bytes including framework allocations. A separate 300-fact Room workload took 82.95 ms to index, 9.98 ms to search and 12.87 ms to compose a lesson. The malformed-first fake provider recovered in the tested case. The persistent failure simulation retained local results. These cases do not estimate a real service success rate.

Generated example from the original fixture

> Le pressiomètre est ___.
>
> une sonde de mesure de déformation • un instrument de mesure de charge hydraulique • un assemblage de transmission du couple • une vis de forage

The first option restores the exact sentence. Quick extractive summary

> [1] Le trépan est un outil de fragmentation de roche.
>
> [2] Le pressiomètre est une sonde de mesure de déformation.
>
> [3] Cycle: préparation → forage → nettoyage

These examples test recall and coverage. Distractor plausibility, advanced pedagogical value and the accuracy of an external explanation still need subject-matter review.
