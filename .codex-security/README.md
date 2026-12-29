# Codex Security scan setup

Files for scanning Kalium with the [Codex Security CLI](https://learn.chatgpt.com/docs/security/cli)
(`npm install -g @openai/codex-security@latest`).

| File | Purpose |
|---|---|
| `components.json` | Splits the repo into components that are scanned separately and merged into one report. |
| `codex-security.yaml` | Scan settings: excluded paths. |

| Component | Paths | Covers |
|---|---|---|
| `crypto-core` | `core` | Cryptography, libsodium, shared utilities |
| `data` | `data` | Network, persistence, protobuf |
| `domain` | `domain` | Messaging, calling, backup, cells, user storage |
| `logic` | `logic` | Use cases, sync, feature logic |
| `app-extensions` | `nse`, `share` | iOS notification service and share extensions |
| `build-and-ci` | `.github`, `buildSrc`, `plugins`, `scripts`, `tools`, `gradle`, root Gradle files | Build and release tooling |

## Run a scan

From the repository root:

```sh
codex-security scan-components . \
  -c .codex-security/codex-security.yaml \
  --components-file .codex-security/components.json \
  --output-dir ../kalium-security-results \
  --max-total-cost 100 --show-cost
```

- Choose your own budget: `--max-total-cost` splits one budget across all components, `--max-cost` caps each
  component. A scan that hits its limit stops early and can save a partial result with no findings.
- `--output-dir` must be outside the repository. **Never commit scan results**: they describe unfixed issues.
- Git-ignored files, such as `build/` output, are skipped automatically.
- When scanning Kalium as the `wire-prism` submodule, check which commit is checked out first.

## Keep these files trusted

The CLI trusts `codex-security.yaml` like command-line options: it can exclude paths, change limits and add
model instructions. Changes go through CODEOWNERS review, and CI should load these files from the default
branch, never from the branch being scanned.

When modules are added or moved, update `components.json` so new code lands in a component.
