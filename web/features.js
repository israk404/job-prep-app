// Everything the app can do, in one list. Each line opens the place where it is done.
import { h, btn } from './ui.js';

const ALL = [
  ['Add', [
    ['Photos, screenshots, PDFs or text', 'Any layout. You choose what it becomes: MCQ, written questions, notes or words.', 'add'],
    ['See them large first', 'Tap a photo, or “See the pages” of a PDF. Swipe to the next one, tap to enlarge.', 'add'],
    ['Work in the background', 'Press Start and close the app. A notice tells you when it is ready.', 'add'],
    ['Exam, year and question numbers', 'You choose them, so nothing is guessed. Only the numbers you want are taken.', 'add'],
    ['Tell the AI', 'For example: only 1 to 100, skip the other year.', 'add'],
    ['Questions from any text', 'Questions with options are copied. From any other text the AI makes some.', 'add/text'],
    ['Notes with hidden key words', 'Easy lines from your text or photo. The AI adds what exams often ask with it, and a way to remember it.', 'add/text'],
    ['Only a question', 'Write one, choose Note or Written, and the AI answers it.', 'add/text'],
    ['Words', 'Paste twenty words and get twenty cards.', 'add/text'],
    ['Big PDFs in parts', 'Choose the pages and go on another day. Finished pages are remembered.', 'add'],
    ['Repeats are noticed', 'Pages you already have are not read, so they cost nothing.', 'add/left'],
    ['Bring back what was left out', 'Questions of another exam or other numbers.', 'add/left'],
    ['From another app', 'Share a photo, a PDF or some text with Job Prep. Or mark text and choose Job Prep.'],
    ['Current affairs', 'Copy a request, give it to ChatGPT, paste its answer. Every fact keeps a link to its source.', 'news']]],
  ['Review', [
    ['Look closely', 'With its picture. Correct the text, options, answer, explanation and subject.', 'review/look'],
    ['Ready to approve', 'All of them with one tap, where the answer is confirmed and nothing looks wrong.', 'review/ready'],
    ['Hide the words you want to be asked', 'In a note, tap a word to hide it or show it.', 'review/note'],
    ['Let the AI look again', 'For one question or for many: Select, then Ask the AI.', 'review'],
    ['Let the AI write it better', 'Under every note, word and written answer, when it does not help you enough.', 'review'],
    ['Answers that change with time', 'Office holders, records and the like come back for a look.', 'review/old'],
    ['Name an exam', 'When no page showed its name and year.', 'names']]],
  ['Learn', [
    ['Today’s sheet', 'What to repeat and what is new, ten at a time. Five answers keep the day.', 'today'],
    ['Your own notes and words', 'They take every third place among the new things.', 'learn/today'],
    ['Ask ChatGPT', 'Under every answer. Opens the app with the question and its options.', 'learn/today'],
    ['Explain simply, check answer, edit', 'Beside it. If the AIs do not confirm an answer, it goes back to Review.', 'learn/today'],
    ['Save as note', 'Keeps the fact of a question as a note.', 'learn/today'],
    ['Your mistakes', 'All you missed in one list. Practise ten, or let one rest.', 'mistakes'],
    ['Last seven days', 'Read through it, with or without the answers.', 'week'],
    ['Extra practice', 'More than today’s goal.', 'learn/more']]],
  ['Written exam', [
    ['Model answers', 'Add a written paper or one question. The AI writes an easy, full answer with its key points, and a second AI checks it.', 'written'],
    ['Practise one', 'Write on paper while the clock runs, then tick the points you had.', 'written'],
    ['A whole paper', 'A past paper or a mixed one, with time and marks.', 'paper'],
    ['Let ChatGPT mark it', 'It gets the question and the points. You send it a photo of your handwriting.', 'written'],
    ['Maths and translation', 'Every step of the solution, or a good translation with the hard words.', 'written']]],
  ['Listening', [
    ['Questions read aloud', 'The phone asks, waits and says the answer. Also with the screen off. Calculations and spelling are left out.', 'listen'],
    ['Choose what you hear', 'The last seven days, your mistakes, one topic, notes or words.', 'listen'],
    ['Speed and time to think', 'Three steps each.', 'listen']]],
  ['Topics', [
    ['A page for every topic', 'Its notes to read, its questions, and how much of it you know.', 'bank'],
    ['Next topic', 'In Today: where you can win the most marks now.', 'today'],
    ['Notes from a topic', 'One tap turns the facts of its questions into short notes. For maths these are the rules, for vocabulary word cards.', 'bank'],
    ['A lesson by ChatGPT', 'On the page of a topic. It is told what you got wrong there.', 'bank'],
    ['Maths step by step', 'Under the answer: Show the steps.', 'subject/math'],
    ['Same type, new numbers', 'Under a calculation. The AI makes new ones, and the app checks them before you see them.', 'subject/math']]],
  ['Tests and progress', [
    ['Daily test', 'A few questions from the last days.', 'daily'],
    ['Model test', 'Choose number, time, balance of subjects and marks taken off. Or take one past paper.', 'tests'],
    ['Not sure', 'Mark the answers you only guess, and see whether guessing wins or loses marks.', 'tests'],
    ['Progress', 'What you would know in the exam today, weak topics, your days.', 'progress'],
    ['Search', 'Any word in your questions, notes and words.', 'bank']]],
  ['Your habit', [
    ['Daily goal and exam date', 'Light, normal, strong or your own numbers.', 'settings/goal'],
    ['Pause for illness or travel', 'Your streak waits.', 'settings/goal'],
    ['Reminders and pop-up questions', 'Pop-ups come only after a missed goal.', 'settings/reminders'],
    ['Home screen widget', 'Days to the exam, what is left today, one missed question.', 'settings/reminders']]],
  ['Rules', [
    ['Questions before an app opens', 'You choose the apps. Three right answers open them for 15 minutes, or what you like better.', 'rules'],
    ['Games after study', 'Games stay closed until today’s sheet is full.', 'rules'],
    ['Closed at night', 'From 11 pm until morning, or your own times.', 'rules'],
    ['Your own milestones', 'For example 30 right answers every day, or one whole topic. Until then your games stay closed.', 'rules/milestone/new'],
    ['Study alarm', 'It stops after three right answers.', 'rules'],
    ['A mistake on the lock screen', 'One you missed, with its answer. It changes each time.', 'rules'],
    ['Strict pop-ups', 'After a missed day the question comes back until you answer.', 'rules'],
    ['Exam room', 'During a model test the phone shows only the test.', 'rules'],
    ['Strong lock', 'You cannot delete the app or drop a rule in a weak moment. It always ends by itself.', 'rules/lock'],
    ['Your week', 'Time for study next to time in the apps you chose.', 'report']]],
  ['AI', [
    ['Keys and monthly limit', 'The app stops before a month costs more than you allow.', 'settings/ai'],
    ['Which app the Ask button opens', 'ChatGPT, Claude, Gemini or another.', 'settings/ai'],
    ['Update the AI models', 'Copy a prompt, ask Claude, paste the JSON.', 'settings/aiupdate']]],
  ['Safety', [
    ['Save to Google Drive', 'One small file with questions and progress.', 'settings/backup'],
    ['Copies by themselves', 'After every import and once a day. The last 15 are kept.', 'settings/backup'],
    ['Bring back questions or progress', 'They are separate, so either can come back alone.', 'settings/backup'],
    ['Report a problem', 'Copies what the app did lately, without questions or keys.', 'settings']]]
];

export async function features() {
  const row = ([title, text, to]) => to ? btn([h('span.grow', title, h('br'), h('span.small.soft', text)), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = to, 'folder tall') : h('div.folder.tall', h('span.grow', title, h('br'), h('span.small.soft', text)));
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Everything this app can do'), ALL.map(([group, list]) => [h('h2', group), h('div.lines', list.map(row))])];
}
