---
name: synthesize-report
description: Produces a citation-grounded summary across one or more workspace source files for summaries, briefings, literature reviews, or comparisons.
---

# Synthesize a report from sources

A playbook for producing a citation-grounded summary across one or more source
files in the workspace.

## When to use

The user asks for a summary, briefing, literature review, or comparison and the
material is reachable via `list_files` and `read_file`.

## Steps

1. **Inventory.** Run `list_files` for the authorized documents and pick the files most likely to contain the answer.
2. **Skim.** Read each candidate file once. Note the headings and any obvious
   claim sentences.
3. **Extract.** For every claim worth keeping, capture:
   - the claim in one sentence,
   - the shortest supporting quote (≤ 25 words), and
   - the file path.
4. **Group.** Cluster claims by topic, not by source file.
5. **Compose.** Use short sections with cited findings and open questions.
6. **Self-check.** Re-read the draft and remove any sentence that is not
   supported by a citation.

## Output

End the Markdown report with a `## Sources` section listing every cited file.
For a save request, submit the report for user approval through `propose_report`.
