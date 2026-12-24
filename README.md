# Job Prep

A personal Android app for preparing for Bangladesh government job exams. It turns photos, screenshots and PDFs of question papers into a checked question bank that stays on the phone.

## What works now (0.1)

- Add photos, screenshots or PDFs. The phone cuts open-book photos into pages and columns by itself.
- Before any AI is used, the app says which pages or questions are already in the bank.
- Gemini reads the pages. Words the phone's own offline reader cannot confirm are read again by a second AI.
- Each answer is solved without showing the printed one, then compared with it. Disagreements go to a review list.
- Questions are filed by subject, topic and exam.
- Backups are made after every import and once a day. The last 15 are kept. Keys are never in a backup.

Still to come: spaced repetition, daily goal and test, pop-up questions, model tests, written answers, automatic Google Drive backup.

## Parts

| Folder | What it holds |
| --- | --- |
| `src/core` | All rules and storage, in plain Kotlin. Runs on the phone and on a computer. |
| `web` | The screens. |
| `android` | The Android shell: database, locked keys, file access, background work. |
| `dev` | Runs the real app in a computer's browser. |
| `test` | Tests, with a pretend AI. |

## Build

`build.sh` uses only Ubuntu packages, npm and the Kotlin compiler inside Gradle. Its first lines list what to install.

    ./build.sh test
    ./build.sh apk

Never put AI keys, the signing key, book pages or question data in this repository. It is public.
