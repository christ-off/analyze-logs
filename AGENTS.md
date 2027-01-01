## Instructions

- Keep it simple stupid
- Give your honest assessment: when you disagree or see a problem, say so and explain why
- The tool uses SQLLite and manage its structure using Liquibase
- Commit using the current identity
- Ensure that test coverage is relevant
- When upgrading cover maven, javascript and github actions
- The current logs are stored in project root logs.db

## Git workflow

- `master` is the main branch of this project: commit and push directly on it, unless told otherwise.
- Do not create feature branches or open pull requests unless explicitly asked.

## GitHub Actions

- Actions are pinned to a commit SHA (enforced by GitHub), with the version as a trailing comment: `uses: actions/checkout@<sha> # v7.0.1`.
- Only update action versions when asked.
