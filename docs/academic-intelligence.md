# Smart Bubble — Your Personal Academic Intelligence

Learn. Research. Teach. Create.

## Release notes for the development branch

* **Agent** keeps conversation history, selection, file, image, Library and voice input. The executable chat registry is read-only. Old document and thesis commands are inert. Open Thesis or Reformatting for those operations.
* **Library → Subjects** links existing materials by year, semester, chapter and type. Import or attach a document, index it, then open Learn, Practice or Progress. When the material lacks enough supported evidence, change the scope or add a source.
* **Subject tools** opens Lecture notes, Teaching Studio, Research Data Lab or Academic Autopilot. Roles prioritize different suggestions and tools without changing access or making separate copies of a course.
* **Settings** and the Agent menu share preferences. Choose Offline for local-only requests. Hybrid is the default, with per-request permission for external requests. The notification bubble needs Android 11 or newer and system authorization.
* **Thesis → Research Brain** keeps its three tabs. Saved paper comparisons, claim checks, numbered headings, persisted collapse state and outline history support review before transfer.

## Architecture and data flow

```mermaid
flowchart TD
  Chat[ChatScreen] --> VM[SmartBubbleViewModel]
  Share[Android intent] --> Review[Review dialog]
  Review --> VM
  VM --> Agent[AcademicAgent]
  Agent --> Read[AgentService Library read]
  Agent --> Gate{Mode and permission}
  Gate -->|Question| Router[Existing sequential router]
  Gate -->|Paper query| Search[Research Brain Discovery]
  Router --> Boundary[NetworkBoundary]
  Search --> Boundary
  Thesis[Thesis Builder] --> Brain[Research Brain]
  Brain --> Approval[Approved thesis operations]
  Brain --> Search
  Library --> Links[Subject memberships]
  Links --> Extraction[File readers and existing OCR]
  Read --> Extraction
  Extraction --> Facts[Room facts and FTS4]
  Facts --> Graph[Reasoning]
  Graph --> Learning
  Graph --> Assessment
  Learning --> Study[StudyWorkspace]
  Assessment --> Study
  Study --> Memory[Exposures and scheduled review]
  Memory --> Learning
  Memory --> Assessment
  Tools[Teaching Studio and Plans] --> Learning
  Tools --> Assessment
  Tools --> Export[Existing PDF and DOCX engines]
  Lab[Data Lab] --> Export
```

The Android module and Midnight Indigo navigation are unchanged in structure. The academic package contains Kotlin services, Room entities and Compose surfaces. There is no new provider list, model runtime, database, speech model, OCR engine or document engine. The main adapters remain in SmartBubbleViewModel. AcademicAgent has only two external callbacks. It does not parse assistant output as commands. Even if a model emits legacy syntax, no dispatch occurs. The only local slash action is the conversation clear confirmation. Study shortcuts open configuration without submitting an assessment.

### Local, online and hybrid

Offline responses rank selected passages with local text matching. Quoted material carries document titles and available locators. Hybrid prefers matches for simple questions and considers external assistance for complex questions, unavailable evidence or explicit paper queries. Online uses configured providers when compatible and connected. Each nonlocal request requires consent. A paper search sends its query to Discovery, independently of AI. A provider request can include the question, four recent messages capped at 600 characters each and eight passages capped at 1,000 characters each. Provider failure falls back to available excerpts. No network enrichment runs in the background. The HTTP interceptor cancels tracked calls on entering Offline and rejects new provider, open-access and discovery requests before transport. This is application-level control, not a device firewall. Android backup, file pickers, storage providers and system services have their own policies.

Explicitly enabled enrichment requires a second confirmation on one source. Enrichment.kt accepts a bounded object containing only concept, relation and value. Both spans must occur in the quote. Only five relationship types are allowed. Duplicates are rejected, conflicting definitions flagged and proposals excluded from the graph until reviewed. There are no downloaded rules, executable expressions, automatic model training or claims that a span match establishes truth.

A lesson also offers an open response. Offline, its rubric flags literal mentions of up to six key concepts and invites review of reasoning, evidence and limitations. A mention is not a score. In Online or Hybrid mode, learners can explicitly request an advanced prompt or feedback. Consent covers that exercise, up to 4,000 characters of the answer and up to six passages of 700 characters. The same provider routing is used. A closed JSON schema, bounded passage numbers, a source recheck and an inert text display limit the result. Citations indicate which supplied passages the model selected. Human review is essential for factual accuracy and assessment. These suggestions are never added to mastery or a grade.

### Academic Library and cognitive services

Room migration 8 → 9 adds subjects, subject_documents, facts, fact_search, exposures, academic_records and record dependencies. Memberships reuse document IDs. Fact keys bind the subject, document, locator and excerpt. Source content digests support explicit reindexing. Foreign keys and invalidation triggers remove stale evidence and dependent records. Removing a membership does not delete the physical document. Clear learning history per subject from Progress. Preferences use the existing local preferences pattern. No student identity is needed.

```mermaid
flowchart LR
  Document --> Membership
  Subject --> Membership
  Membership --> Fact
  Fact --> FTS4
  Fact --> Exposure
  Fact --> Dependency
  Dependency --> Record[Exam, lesson, bank or plan]
  Exposure --> Mastery[Concept posterior and review date]
```

Knowledge.kt segments original text, recognizes explicit English, French and Arabic patterns, and keeps unsupported passages as quotations. Confidence is a rule threshold capped by source confidence. It is not a measured truth probability. Extracted material is bounded to 300,000 characters and 1,500 facts per input. The view reads up to 3,000 facts, 100 search hits, 5,000 recent exposures and 100 recent activity records per subject. Reasoning excludes pending, low confidence and conflicting premises. Traversal keeps visited nodes, explicit edge types and source paths. Formula support is a closed list. FTS is lexical and cannot infer synonyms or missing relationships.

Learning ranks passages using term frequency, evidence confidence, chosen strategy and weak concepts, then restores source order. Quick, standard and detailed cap results at 3, 8 and 18 passages. Due reviews, weaknesses and prerequisite edges influence strategy. The map is a bounded list of source-backed paths. Open Practice for feedback or choose Examination to defer answers. Exam state, navigation and absolute deadlines are persisted. Expired exams finalize when opened. The mastery estimate is the mean of a beta posterior with one prior success and one prior failure. Each graded response adds its score to successes and the remainder to failures. Scheduling uses an SM-2 variant with one-day and six-day initial intervals and a 365-day ceiling. These are learning aids, not externally validated measures of achievement.

### Assessment and safe extension

Question stores evidence keys, concepts, family, objective, prompt context, expected answer, alternatives, explanation, grading mode and fingerprint. The seeded generator samples a bounded number of candidates. It checks premises, unique completions, numeric dimensions, answer round trips and choice uniqueness. Equivalent tasks share a fingerprint across renderers. Ranking penalizes repeated concepts, families and options. Review intentionally reuses due fingerprints. Missing evidence yields fewer questions. The generator supports exact reconstruction, sequence and matching credit, numeric tolerance and equivalent units. Recall, understanding and application are implemented. Analysis additionally requires two linked, unambiguous, acyclic ordering statements in the same language. Unsupported objectives return no candidates. There is no automated final essay grade.

1. To add a family, append to Family without changing persisted names or localization order. Add its label and prompt in all three locales. State the evidence predicate, cognitive demand, answer type and competing answers. Use a shared task identifier for semantically identical questions. Reject uncertain and ambiguous cases. Exercise distractors, answer validation, evidence removal, reproducibility and exposure history.
2. To add a domain rule, register supported dimensions in Measure and an exact equation in Equation. Supply unit conversions, a finite parameter domain, nonzero divisors, admissible results and independent numerical examples. Add negative tests for malformed expressions and dimension errors. Never interpret user text or remote code. Current families cover distance, speed, rectangular area, molar concentration and arithmetic mean.
3. Re-run the candidate fixture and report actual acceptance, duplicates, coverage and objective distribution. Do not change pass thresholds to meet a quota.

### Additional workspaces

* Research Brain compares literal matches from available abstracts and excerpts. Its local paper graph uses shared title and keyword terms. Missing matches only describe the selected corpus. Related results do not imply endorsement or citation. Existing retrieval, DOI checks, proposed-versus-accepted outlines, approval and transfer remain in Research Brain. Ordering uses accessible controls. Semantic contradiction detection and drag-and-drop are not guaranteed.
* Academic Bubble uses a notification, conversation shortcut and Android bubble metadata. No overlay, accessibility service, resident recorder or screen capture is used. Shared content requires review. Local file URLs and the app's own file provider are rejected.
* Lecture notes records to a chosen destination on explicit request. Recording ends on stop or dismissal. Play imported audio, review an imported UTF-8 transcript or dictate live with supported on-device recognition. File transcription is not automatic. Saving writes a DOCX, links the subject and indexes reviewed notes. Study tools use those same sources.
* Teaching Studio builds editable lesson excerpts, questions, answer keys and a basic scoring rubric. Save a resource in the subject bank or print via DOCX/PDF. Lessons and keys are excluded from the default question export. Teachers must review wording, answers and grades.
* Research Data Lab accepts UTF-8 CSV and the first worksheet of supported XLSX via OoxmlReader. It rejects formula cells, truncation and malformed grids. Limits include 4 MiB, 5,000 data rows and 60 columns. Only wholly numeric nonblank columns receive numeric statistics. Blank cells are excluded. Sample SD uses n−1 and Pearson uses complete pairs and requires nonzero variance. Histograms, frequency bars, paired scatter and a paged table are local. Export contains statistics and up to 100 categories. Correlation does not establish causality.
* Autopilot provides six fixed, inspectable local goals. Plans.resume reconstructs a dependency chain from the local goal and completed prefix. AgentEngine runs it with a per-run ToolRegistry restricted to the current subject and a single read-only study tool. No persisted tool names are executed. The transient execution state can be discarded because the academic record stores each completed result and its dependencies. A topic is a literal filter. Every plan has three or four steps. Steps compose evidence, prerequisites, comparisons, weak concepts or practice material. Room checks the prior checkpoint and source ownership before saving each step. Resume after a pause, interruption or missing evidence. No remote work or thesis writes run in a plan.

### Validation and limitations

See [the implementation journal](academic-implementation.md) for the baseline, tests and checkpoints. Run Gradle tasks assembleDebug, assembleDebugAndroidTest, testDebugUnitTest and lintDebug. Dispatch Release-apk.yml with run_tests=true for both Android emulators, reports, release signing and manifest verification. Only use the signed artifact after checking the corresponding run and SHA256SUMS.txt. A physical phone, live providers, real university materials and signed upgrade installs require separate checks.
