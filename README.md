# Job Prep

A personal Android app for preparing for Bangladesh government job exams. It turns photos, screenshots and PDFs of question papers into a checked question bank that stays on the phone.

## What it does (0.7)

- **Add** photos, screenshots, PDFs or any text. The person says what it becomes (MCQ, written questions, notes, words), chooses the exam and year, may limit the question numbers, and can tell the AI what to skip. Photos and PDF pages can be seen large before: swipe to the next one, enlarge with two fingers. What was left out is listed and can be brought back.
- **Work in the background.** After Start the app can be closed. The phone turns tilted photos straight, cuts pages between their columns (never through a question), reads them itself, compares them with the bank, and leaves out what is already there before any AI is paid. The AI reads and checks side by side with it. The work survives a lost connection, a daily limit, a restart of the phone and the app being stopped, and a notice says when something waits.
- **Notes and words.** Notes are short lines in easy words with the key words hidden, and one line that helps to remember them. The AI adds what exams often ask together with the source; these lines stand apart in Review, and a second AI takes out what it cannot confirm. A question alone is enough: the AI answers it. Words become cards with meaning, synonyms, opposite, an example and a way to remember them. Text that holds no questions can be turned into questions; those are marked as made by AI.
- **From any app.** Shared photos, PDFs and text, or text that was marked, can be sent to Job Prep. "Save as note" stands under every answered question.
- **Review desk.** Nothing is learned or tested before the person has approved it. There are two groups: what needs a close look, with the reason, and what is ready to approve together. Each question is shown with its own piece of the page and with what the source and every AI say. Everything can be corrected in place. Options an AI has missed are looked for again. When an AI does not agree with the printed answer, a better one or a slower second look decides whether the person has to.
- **Learn.** Spaced repetition with FSRS-6, ten at a time, new and old mixed, questions and cards mixed. Under every answer: ask ChatGPT or another AI app, explain simply, check the answer again, edit. An answer the AIs do not confirm goes back to the review desk.
- **Topics.** Every topic has a page with its notes to read, its questions and how much of it is known. "Next topic" names the one where most marks can be won. One tap turns the questions of a topic into short notes, for maths into rules and formulas, for vocabulary into word cards. Each question is used once.
- **Maths.** "Show the steps" explains a calculation line by line. "Same type, new numbers" makes fresh questions; the app works out the result itself, and a second AI has to find the same answer.
- **Written exam.** Written papers are copied with their marks. The best AI there is a key for writes the points of a full answer and an easy model text, building on what the source prints, a second one checks them, and they wait in Review like everything else. Whatever does not help enough can be written better with one tap. The person writes on paper against the clock and ticks the points that were there; a question counts as known from 60 %. Whole papers, past or mixed, end with marks. ChatGPT can be asked to mark a photo of the handwriting.
- **Current affairs.** The app writes a request for an AI that can search the web, the person pastes its answer, and every fact waits in Review with a link to its source. Facts without a source are not taken.
- **Listening.** The phone's own voice reads questions, notes and words aloud, waits, and says the answer, also with the screen off. Bangla and English are read by their own voices.
- **Lists to read.** The last seven days, and one list of mistakes that a question leaves when it is remembered for three weeks.
- **Guessing.** In a test, answers can be marked as not sure. The result shows whether guessing won or lost marks.
- **Subjects follow the person's own papers.** The balance of new questions and of model tests starts with a general mix and moves toward the papers that were added. A BCS, bank or primary balance can be chosen for a test.
- **Answers that change with time**, such as office holders, are marked and come back for a look.
- **Daily sheet**, streak with spare days, short comeback days, daily test and model tests.
- **Progress**, reminders, pop-up questions after a missed goal, and a home screen widget with one missed question.
- **Rules.** Apps the person has chosen, such as Facebook or a game, open only after a few right answers, and then for some minutes by the clock. The price rises with every opening and falls to one question when the day's sheet is full. Games can stay closed until then, all chosen apps can be closed at night, and own milestones (one time, every day, on chosen days) can close or open them. There is always a "No" button and two short emergencies a day. Calls, SMS, the camera, the settings and money apps are never closed. On a phone that holds back pages from the background, the same questions come as a window over the app. When the phone had stopped Job Prep and an app was opened meanwhile, the page Rules says so and tells what to switch on.
- **Study alarm** that stops after three right answers, strict pop-ups after a missed day, a missed question on the lock screen, and a weekly page with the time for study next to the time in the chosen apps.
- **Strong lock**, only if the person wants it: a tiny app of its own, set up once with a PC as the phone's device owner. While it is on, Job Prep cannot be removed or stopped, and a rule becomes easier only after 24 hours. It always ends by itself (the first one after a day), can be left with 24 hours to wait, or at once with the PC, and it opens everything if Job Prep has trouble. It does not block a factory reset, USB debugging or other installations.
- **Two separate databases**: the questions, and the person's progress. Either can be restored alone.
- **Backups** after every import and once a day, in the app and in Download/Job Prep. One button hands a backup to Google Drive's own save screen, without any API. Android may also keep the newest one in the person's Google account. Keys are never in a backup.
- **AI models that stay up to date.** The app writes a prompt with its present list; Claude or another AI answers with a JSON; the app checks every model with its company, lets new readers copy a small Bangla test, and shows old and new before anything changes.

## Parts

| Folder | What it holds |
| --- | --- |
| `src/core` | All rules and storage, in plain Kotlin. Runs on the phone and on a computer. |
| `web` | The screens, and `work.html`, the page that nobody sees and that gets photos and PDF pages ready. |
| `android` | The Android shell: database, locked keys, file access, background work. |
| `lock` | The strong lock: a small Android app without any library, and the files for the PC that set it up and remove it. |
| `data` | A list of Bangla words from the Bangla data of [Tesseract](https://github.com/tesseract-ocr/tessdata) (Apache License 2.0). It helps to notice misread letters. |
| `dev` | Runs the real app in a computer's browser. `dev/phone` plays scenes with the phone's own code on a pretend phone. |
| `test` | Tests, with a pretend AI. |

## Build

`build.sh` uses only Ubuntu packages, npm and the Kotlin compiler inside Gradle. Its first lines list what to install.

    ./build.sh test
    ./build.sh apk
    ./build.sh lock      # the strong lock and its files for the PC
    ./build.sh play      # after both: the gate, the alarm and the lock on a pretend phone

Never put AI keys, the signing key, book pages or question data in this repository. It is public.
