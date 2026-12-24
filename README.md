# Job Prep

A personal Android app for preparing for Bangladesh government job exams. It turns photos, screenshots and PDFs of question papers into a checked question bank that stays on the phone.

## What it does (0.2)

- **Add** photos, screenshots or PDFs. The phone cuts and reads the pages itself and says what is already in the bank before any AI is used.
- **Review desk.** Nothing is learned or tested before the person has approved it. Each question is shown with its own piece of the page, the printed explanation, and what the source and every AI say. Text, options, answer, explanation and subject can be corrected in place. Many questions can be sent to the AI again at once.
- **Learn.** Spaced repetition with FSRS-6, ten questions at a time, new and old mixed. Wrong ones return in the same round.
- **Daily sheet.** Old questions, new questions and a short test. Five answers keep the day, the goal is counted separately, and spare days cover a missed day. After days away the next day is short.
- **Model tests** by the split of a real BCS paper, by subject or as one past paper, with time and negative marks.
- **Progress**, reminders, a home screen widget, and pop-up questions after a missed goal.
- **Backups** after every import and once a day. The last 15 are kept. Keys are never in a backup.

Still to come: written answers, automatic Google Drive backup.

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
