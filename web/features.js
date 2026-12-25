// Everything the app can do, in one list. Each line opens the place where it is done.
import { h, btn } from './ui.js';

const ALL = [
  ['Add questions', [
    ['Photos, screenshots and PDFs', 'Any layout. The phone reads them first, without AI.', 'add'],
    ['Big PDFs in parts', 'Choose the pages, pause, and go on another day. Finished pages are remembered.', 'add'],
    ['Repeats are noticed', 'Pages and questions you already have are shown before any AI is paid.', 'add'],
    ['Share from another app', 'In your gallery or files, choose Share, then Job Prep.']]],
  ['Review', [
    ['See every question with its picture', 'Correct the text, options, answer, explanation and subject.', 'review'],
    ['Approve many at once', 'Where the AIs agree and no word looks wrong.', 'review/ready'],
    ['Let the AI look again', 'For one question or for many: Select, then Ask the AI.', 'review'],
    ['Answers that change with time', 'Office holders, records and the like come back for a look.', 'review/old'],
    ['Name an exam', 'When no page showed its name and year.', 'names']]],
  ['Learn', [
    ['Today’s sheet', 'Old and new questions, ten at a time. Five answers keep the day.', 'today'],
    ['Ask ChatGPT', 'Under every answered question. Opens the app with the question and its options.', 'learn/today'],
    ['Explain simply, check answer, edit', 'Beside it. If the AIs do not confirm an answer, it goes back to Review.', 'learn/today'],
    ['Your mistakes', 'Only questions you missed before.', 'learn/mistakes'],
    ['One subject or topic', 'Open a subject and practise ten of its questions.', 'bank'],
    ['Extra practice', 'More than today’s goal.', 'learn/more']]],
  ['Tests and progress', [
    ['Daily test', 'A few questions from the last days.', 'daily'],
    ['Model test', 'Choose number, time, subjects and marks taken off. Or take one past paper.', 'tests'],
    ['Progress', 'What you would know in the exam today, weak topics, your days.', 'progress'],
    ['Stubborn questions', 'Rest them or add your own memory trick.', 'stubborn'],
    ['Search', 'Any word in your approved questions.', 'bank']]],
  ['Your habit', [
    ['Daily goal and exam date', 'Light, normal, strong or your own numbers.', 'settings/goal'],
    ['Pause for illness or travel', 'Your streak waits.', 'settings/goal'],
    ['Reminders and pop-up questions', 'Pop-ups come only after a missed goal.', 'settings/reminders'],
    ['Home screen widget', 'Days to the exam, what is left today, one missed question.', 'settings/reminders']]],
  ['AI', [
    ['Keys and monthly limit', 'The app stops before a month costs more than you allow.', 'settings/ai'],
    ['Which app the Ask button opens', 'ChatGPT, Claude, Gemini or another.', 'settings/ai'],
    ['Update the AI models', 'Copy a prompt, ask Claude, paste the JSON.', 'settings/aiupdate']]],
  ['Safety', [
    ['Save to Google Drive', 'One small file with questions and progress.', 'settings/backup'],
    ['Copies by themselves', 'After every import and once a day. The last 15 are kept.', 'settings/backup'],
    ['Bring back questions or progress', 'They are separate, so either can come back alone.', 'settings/backup']]]
];

export async function features() {
  const row = ([title, text, to]) => to ? btn([h('span.grow', title, h('br'), h('span.small.soft', text)), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = to, 'folder tall') : h('div.folder.tall', h('span.grow', title, h('br'), h('span.small.soft', text)));
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Everything this app can do'), ALL.map(([group, list]) => [h('h2', group), h('div.lines', list.map(row))])];
}
