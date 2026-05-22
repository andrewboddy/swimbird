
For this document the term "secrets" means: passwords, security tokens, API Keys and personal numbers (personnummer)

# Security Rules
- Never include secrets in the code
- Never commit secrets within the code
- Never log secrets or session IDs
- Secrets can be written to properties files, .yaml, .config type files IF the file is in .gitignore

# Project Overview
This is a take-home exam submission: a self-contained HTTP price service for FX and equity data.
The examiner will run it, test it, and discuss the design in a live session.

# Build Tool
Use Gradle. Never use Maven or create a pom.xml.

# Architecture Rules
- Do not introduce any external infrastructure dependencies (no databases, no caches, no message brokers).
  The service must start with one command and have no external processes.
- The binary store in `/store` (memory-mapped files) is intentional for scalability — do not refactor
  back to heap arrays (int[], double[]). This is the answer to the production-scale requirement.

# Data Paths (relative to fx-service/ working directory)
- Snapshot (CSV source):  ../requirements/candidate_exam/snapshot
- Binary store (mapped):  ../store  — generated automatically on first startup, do not delete

# Testing Rules
- Tests load the real snapshot data via the Spring application context. Do not mock the data layer.
- The red team tests in RedTeamTest.java are adversarial by design — do not simplify them.
