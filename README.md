# Job Prep

A personal Android app for preparing for Bangladesh government job exams. It turns photos, screenshots and PDFs of question papers into a checked question bank that stays on the phone.

## What it does (0.3)

- **Add** photos, screenshots or PDFs. The phone cuts and reads the pages itself and says what is already in the bank before any AI is used. From a big PDF the person chooses how many pages to do now, can pause at any time, and goes on another day. The app remembers finished pages, also when the same file is added again.
- **Review desk.** Nothing is learned or tested before the person has approved it. Each question is shown with its own piece of the page, the printed explanation, and what the source and every AI say. Everything can be corrected in place. Where the AIs agree and no word looks wrong, all questions can be approved together; the others wait for a look of their own.
- **Learn.** Spaced repetition with FSRS-6, ten questions at a time, new and old mixed. Under every answer: ask ChatGPT or another AI app, explain simply, check the answer again, edit. An answer the AIs do not confirm goes back to the review desk.
- **Answers that change with time**, such as office holders, are marked and come back for a look.
- **Daily sheet**, streak with spare days, short comeback days, daily test and model tests by the split of a real BCS paper.
- **Progress**, reminders, pop-up questions after a missed goal, and a home screen widget with one missed question.
- **Two separate databases**: the questions, and the person's progress. Either can be restored alone.
- **Backups** after every import and once a day, in the app and in Download/Job Prep. One button hands a backup to Google Drive's own save screen, without any API. Android may also keep the newest one in the person's Google account. Keys are never in a backup.
- **AI models that stay up to date.** The app writes a prompt with its present list; Claude or another AI answers with a JSON; the app checks every model with its company, lets new readers copy a small Bangla test, and shows old and new before anything changes.

Still to come: written answers.

## Parts

| Folder | What it holds |
| --- | --- |
| `src/core` | All rules and storage, in plain Kotlin. Runs on the phone and on a computer. |
| `web` | The screens. |
| `android` | The Android shell: database, locked keys, file access, background work. |
| `data` | A list of Bangla words from the Bangla data of [Tesseract](https://github.com/tesseract-ocr/tessdata) (Apache License 2.0). It helps to notice misread letters. |
| `dev` | Runs the real app in a computer's browser. |
| `test` | Tests, with a pretend AI. |

## Build

`build.sh` uses only Ubuntu packages, npm and the Kotlin compiler inside Gradle. Its first lines list what to install.

    ./build.sh test
    ./build.sh apk

Never put AI keys, the signing key, book pages or question data in this repository. It is public.
