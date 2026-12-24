# GitHub Action test files

Files the `Action Test` workflow (`.github/workflows/action-test.yml`) lints with this repository's
own `action.yml` (naftiko/polychro#183). `ok/` holds files that match `schema.json`: a file at the
top of the folder, one in a subfolder with the `.yaml` extension, and one whose name has a space.
`bad/bad.yml` breaks the schema on purpose.
