# Research Brain

Open Thesis Builder and choose Research Brain on the home screen or inside a project. The home screen lists planning sessions. Inside a thesis, only sessions for that project appear. The research profile supplies the level, language, field, objectives, requirements and optional research data. A session saves locally as a private JSON snapshot under Android's no-backup directory. No Room migration is needed.

## Discovery

In Sources, enter a topic, DOI or an author. Search sends the search terms to OpenAlex and Semantic Scholar. AI configuration is unnecessary for search. Filters and API keys accepts optional personal keys held in memory until the workspace closes. OpenAlex uses the api_key query parameter. Semantic Scholar uses x-api-key. Verify DOI sends a DOI to Crossref for a title and DOI check. This check does not verify authorship, peer review or scientific conclusions.

Public access has shared quotas. HTTP 401 and 403 indicate access problems. HTTP 429 means to wait before searching again. The client spaces requests and retries transient failures. Quotas, availability and access terms are set by the providers.

- [OpenAlex authentication](https://help.openalex.org/api/authentication/)
- [Semantic Scholar API](https://www.semanticscholar.org/product/api)
- [Crossref access and authentication](https://www.crossref.org/documentation/retrieve-metadata/rest-api/access-and-authentication/)

Results are cached for the latest successful search. Save papers to retain them across searches. Ranking gives 6 points per matching title term, 3 per keyword match and 2 per abstract term, plus up to 5 for recency, 3 for verification, 1 for publication type availability and up to 2 for citations. Relevance does not measure research quality.

## Working with evidence

Select up to five saved sources. The reader uses a direct, public HTTPS PDF link only after a tap, with a 12 MB response limit. For publisher landing pages use the publisher link and attach a legitimately obtained document. Device files and Library items use existing app extraction. An extracted excerpt is limited to 60,000 characters. Analysis sends up to 3,000 characters per selected paper. Select another passage explicitly when needed. Review OCR, tables and source attributions.

Use Chat to select the academic operation. The send dialog previews the request data, including any recent conversation, section text, profile or excerpts. A provider fallback can transmit the same request to another configured provider. Declining leaves the draft intact. Voice input uses Android speech recognition, which can use an online service. No research session credentials are saved to disk.

Source markers like [S1] refer to the evidence list for that response. Removing a source can leave a historical marker unresolved. Review each claim against the study. The checks cannot establish truth or originality. Literature gaps are provisional.

## Approval and recovery

Review suggested outline branches before adding them to the draft. For a new project, transfer the outline and complete the existing New Thesis form. For an active thesis, the outline proposal appends chapters and leaves existing sections in place. For excerpts and written passages choose a destination, edit the text if needed, then review the proposal. Table insertion expects tab or vertical-bar separated cells and a header. A numbered extraction command refers to the ordinal of the extracted table, so check the caption and cells.

Use the existing Thesis Builder review to accept or reject. Restore a prior revision from History to undo an accepted change. Citations are plain text. Bibliography review can update managed references and separately inserted, unchanged citations. Manually edited and embedded citations need manual checking after changes to style or source order. Numeric citations follow saved source order. Check names, punctuation and local university style requirements before submission. RIS and BibTeX are available through the system file picker.
