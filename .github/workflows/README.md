# Repository automation

<!-- central-workflow-outcomes:begin -->
## Workflow outcomes

Latest completed execution across refs. Append `&view=json` to a badge URL for the exact executor, run/attempt and links; `&view=run` opens the archive when available, otherwise native Actions.
Central outcomes and logs live on this repository's `workflow-outcomes` branch: `runs/<run-id>/<attempt>/` (primary) or `runs/1504479950/<run-id>/<attempt>/` (secondary). Local CI logs stay in native Actions.
After cloning a starter, verify the badge URL uses the new repository ID and confirm it in JSON when an outcome exists; sync refreshes inherited badge IDs. [Live progress and log delivery](https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_OUTCOMES.md#live-progress-subscriptions) are relayed by the Worker without a reporting Actions run.
Central hand-off tracker runs do not count as execution. Reusable workflows are reported by their callers.
A grey unknown badge means no recorded outcome. No logs are stored in this README.

| Workflow | Execution | Outcome |
| --- | --- | --- |
| IDEaz Android GitHub Release | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fandroid-github-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fandroid-github-release.yml&view=run) |
| IDEaz Android Play Release | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fandroid-play-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fandroid-play-release.yml&view=run) |
| Merged Build &amp; Release | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fbuild-and-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fbuild-and-release.yml&view=run) |
| Dependency Submission | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fdependency-submission.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fdependency-submission.yml&view=run) |
| Deploy Jekyll with GitHub Pages dependencies preinstalled | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fjekyll-gh-pages.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fjekyll-gh-pages.yml&view=run) |
| PR CI | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fpr-ci.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fpr-ci.yml&view=run) |
| 📐 Enforce Contribution Guidelines | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fpr-contribution-guidelines-review.yml)](https://workflows.hereliesaz.workers.dev/outcome/1085343418?workflow=.github%2Fworkflows%2Fpr-contribution-guidelines-review.yml&view=run) |

<!-- central-workflow-outcomes:end -->
