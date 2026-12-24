---
name: review-pr
description: Independently review a Linear AI pull request against its approved issue, project constraints, tests and GitHub Actions evidence. Use for an initial review, a revised head or a post-CI evidence check.
---

# Review a Linear AI PR

Use the PR number or URL, approved issue reference and any supplied base, head, run
or artifact links. Resolve missing inputs from the repository and GitHub where possible.

1. Read the [project instructions](../../../AGENTS.md) and applicable local guidance.
   Review independently of the author. Work read-only.
2. Read the linked issue and comments. Confirm explicit approval, then check the live
   PR base and head against the requested revision. Report unresolved identity or scope.
3. Apply the [review procedure](../../../docs/development/REVIEW.md) to the complete diff,
   surrounding implementation and tests. Recheck earlier findings on a revised PR.
4. Inspect the [verification evidence](../../../docs/development/VERIFICATION.md).
   Record what you opened and cite report values. Separate downloaded contents from
   logs, links, pending jobs and author-reported results.
5. Recheck the head. Report the reviewed revision, scope, findings, acceptance and test
   coverage, evidence, limitations and recommendation. Stop without implementing fixes,
   approving, merging, changing settings or starting another task.
