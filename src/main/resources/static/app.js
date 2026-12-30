import { $, calm, element } from './dom.js'
import { confetti, hideSplash, splash } from './effects.js'
import { enable, music, play, unlock } from './sound.js'
import { addTokens, avatar, clearTable, darken, faceUrl, lookAt, react, renderTable, showCard, shuffle, stamp } from './table.js'

const NAME_KEY = 'justkidding.name'
const SESSION_KEY = 'justkidding.session'
const PING_INTERVAL = 25000
const REPLY_LIMIT = 10000
const RETRY_DELAY = 1500
const URGENT_SECONDS = 10
const TICKING_SECONDS = 5
const SEND_BEFORE_END = 1200
const FEATURED = 4            // the most successful fakes get their own card
const TOGETHER = 4            // the others share one
const DRUMROLL = 1500
const TRUTH_PAUSE = 2400
const FACE_SIZE = 256
const MUSIC = { LOBBY: 'party', WRITING: 'thinking', VOTING: 'tense', REVEAL: null, FINISHED: 'party' }

let socket = null
let packs = []
let room = null         // the latest state from the server, or null outside a room
let deadline = null     // in performance.now() time
let scene = ''          // the round and phase on the screen
let revealing = false   // the answers are being revealed one by one
let revealRun = 0       // so that a reveal stops when the game moves on
let joinFailed = false
let sentAtEnd = false
let seatToken = null
let seatName = null
let ownSession = null   // the seat this tab is trying to take again
let reopening = false
let lastSecond = null
let replaced = false    // this player continued in another tab
let lastHeardAt = 0
let waitingSince = null // when we sent a ping that wasn't answered yet

// Storage, which browsers can block

function load(storage, key) {
  try {
    return JSON.parse(window[storage].getItem(key))
  } catch (e) {
    return null
  }
}

function save(storage, key, value) {
  try {
    if (value === null) window[storage].removeItem(key)
    else window[storage].setItem(key, JSON.stringify(value))
  } catch (e) {
    // The game works without it, except for reloading the page.
  }
}

// Every tab can have its own player. The copy for the whole browser is for
// those who closed their tab.
function saveSession(session) {
  save('sessionStorage', SESSION_KEY, session)
  save('localStorage', SESSION_KEY, session)
}

const invitedTo = () => window.location.hash.slice(1).toUpperCase()

// Connection

function connect() {
  const url = new URL('ws', document.baseURI)
  url.protocol = url.protocol.replace('http', 'ws')
  const current = socket = new WebSocket(url)
  waitingSince = performance.now()
  current.onmessage = event => {
    if (current !== socket) return
    waitingSince = null
    lastHeardAt = performance.now()
    receive(JSON.parse(event.data))
  }
  current.onclose = () => { if (current === socket) reconnect() }
}

function disconnect() {
  const old = socket
  socket = null
  old?.close()
}

function reconnect() {
  disconnect()
  if (replaced) return
  $('connection').hidden = false
  setTimeout(() => { if (!socket) connect() }, RETRY_DELAY)
}

function send(type, data = {}) {
  if (socket?.readyState !== WebSocket.OPEN) return toast('No connection. Trying again…')
  socket.send(JSON.stringify({ type, ...data }))
}

function checkConnection() {
  if (!socket) return
  const now = performance.now()
  if (waitingSince !== null) {
    if (now - waitingSince > REPLY_LIMIT) reconnect()
  } else if (now - lastHeardAt > PING_INTERVAL && socket.readyState === WebSocket.OPEN) {
    waitingSince = now
    send('ping')
  }
}

function receive(message) {
  switch (message.type) {
    case 'welcome':
      packs = message.packs
      $('connection').hidden = true
      return resume()
    case 'joined':
      seatToken = message.token
      saveSession({ token: message.token, code: message.code, name: seatName })
      if (reopening) toast(`You're back in room ${message.code}. The game starts over.`)
      reopening = false
      history.replaceState(null, '', `#${message.code}`)
      return
    case 'state':
      playChanges(room, message.room)
      room = message.room
      preloadFaces()
      deadline = room.remainingMillis === null ? null : performance.now() + room.remainingMillis
      return render()
    case 'noSession':
      save('sessionStorage', SESSION_KEY, null)
      if (ownSession?.name) {
        reopening = true
        send('reopen', { code: ownSession.code, name: ownSession.name })
        ownSession = null
        return
      }
      if (room) toast('You were away too long, or the game has ended. Try to join again.')
      seatToken = null
      room = null
      return render()
    case 'left':
      saveSession(null)
      seatToken = null
      history.replaceState(null, '', window.location.pathname)
      $('code').value = ''
      room = null
      return render()
    case 'replaced':
      replaced = true
      room = null
      seatToken = null
      save('sessionStorage', SESSION_KEY, null)
      render()
      return toast('You are playing in another tab. Reload this page to play here.', true)
    case 'error':
      if (reopening) {
        reopening = false
        room = null
        seatToken = null
        render()
      }
      if (!room) {
        joinFailed = true
        renderHome()
      }
      return toast(message.message)
  }
}

function resume() {
  const own = load('sessionStorage', SESSION_KEY) || seatToken && { token: seatToken, code: room?.code, name: seatName }
  const session = own || load('localStorage', SESSION_KEY)
  const elsewhere = !room && invitedTo() && session?.code !== invitedTo()
  ownSession = elsewhere ? null : own
  seatName = session?.name ?? null
  if (session && !elsewhere) send('resume', { token: session.token, onlyIfFree: !own })
  else render()
}

// Drawing. Always with textContent, because players can write anything.

/** Sounds for what is different in the new state. */
function playChanges(before, after) {
  if (!before) return
  if (before.phase !== after.phase || before.round !== after.round) {
    const sound = { WRITING: 'round', VOTING: 'vote', FINISHED: 'win' }[after.phase]
    if (sound) play(sound)
    if (after.phase === 'VOTING') play('shuffle')
  } else if (after.players.length !== before.players.length) {
    play(after.players.length > before.players.length ? 'join' : 'leave')
  } else if (after.phase === 'WRITING' && after.myAnswer !== before.myAnswer) {
    play('send')
  } else if (after.myVote !== before.myVote) {
    play('pick')
  }
}

const me = () => room.players.find(({ id }) => id === room.you)
const hasBot = () => room.players.some(player => player.bot)
const hostName = () => room.players.find(player => player.host)?.name ?? 'the host'

function render() {
  const phase = room?.phase
  const playing = ['WRITING', 'VOTING', 'REVEAL'].includes(phase)
  $('home').hidden = !!room || replaced
  $('room-bar').hidden = !room
  $('lobby').hidden = phase !== 'LOBBY'
  $('game').hidden = !playing
  $('finished').hidden = phase !== 'FINISHED'
  $('players').hidden = !room
  document.body.classList.toggle('seated', !!room)
  // On small screens, the table comes first when it is what everyone looks at.
  const watching = phase === 'LOBBY' || phase === 'REVEAL' || phase === 'WRITING' && me().done
  if (watching && !document.body.classList.contains('watching')) window.scrollTo({ top: 0, behavior: calm.matches ? 'auto' : 'smooth' })
  document.body.classList.toggle('watching', watching)

  const nextScene = room ? `${room.round} ${phase}` : ''
  const changed = nextScene !== scene
  scene = nextScene
  if (changed) {
    revealRun++
    revealing = phase === 'REVEAL'
    clearTable()
    hideSplash()
    $('announcement').textContent = ''
  }
  music(room ? MUSIC[phase] : 'party')
  if (!room) return renderHome()

  $('room-code').textContent = room.code
  renderPlayers()
  if (phase === 'LOBBY') {
    renderLobby()
    if (changed) $('table-text').focus({ preventScroll: true })
  }
  if (playing) renderGame(changed)
  if (phase === 'FINISHED') renderFinished(changed)
}

function renderHome() {
  const code = invitedTo()
  $('home-text').textContent = code ? `You're invited to room ${code}! Enter your name to join.`
    : 'Make up fake answers, fool your friends and find the truth.'
  $('create').hidden = !!code && !joinFailed
}

function renderPlayers() {
  const finished = room.phase === 'FINISHED'
  $('table').hidden = finished
  $('player-list').hidden = !finished
  if (finished) renderScores()
  else drawTable()
}

function renderScores() {
  $('player-list').replaceChildren(...room.ranking.map(player => {
    const item = element('li')
    const you = player.id === room.you
    const face = element('span', 'avatar', avatar(player))
    face.setAttribute('aria-hidden', 'true')
    item.append(face, element('span', you ? 'name you' : 'name', player.name + (you ? ' (you)' : '')),
      element('strong', '', points(player.score)))
    return item
  }))
}

const drawTable = () => renderTable(room, { scoreOf, revealing, text: tableText() })

/** Who the game is waiting for. Players who are away are only waited for shortly. */
function waitingFor() {
  const names = room.players.filter(player => !player.done && player.connected)
    .map(player => player.id === room.you ? 'you' : player.name)
  if (!names.length) return 'Just a moment'
  return `Waiting for ${list(names.length > 4 ? [...names.slice(0, 3), `${names.length - 3} others`] : names)}`
}

function tableText() {
  const { phase, players } = room
  if (phase === 'LOBBY') return [room.code, `${players.length} at the table`]
  if (phase === 'REVEAL') return ['', '']
  return [`${players.filter(player => player.done).length} of ${players.length} ready`, waitingFor()]
}

// The new points would give away the answers that are still to be revealed.
const scoreOf = player => revealing ? player.score - player.gained : player.score

const points = n => `${n} ${n === 1 ? 'point' : 'points'}`

function renderLobby() {
  const { settings, host } = room
  if (!$('pack').options.length) $('pack').append(...packs.map(pack => new Option(pack.name, pack.id)))
  $('pack').value = settings.packId
  $('rounds').value = settings.rounds
  $('seconds').value = settings.writingSeconds
  $('settings-fields').disabled = !host
  const pack = packs.find(({ id }) => id === settings.packId)
  $('pack-description').textContent = pack.description
  const missing = pack.minPlayers - room.players.length
  $('bot').hidden = !host
  $('toggle-bot').textContent = hasBot() ? 'Remove the bot' : 'Add a bot'
  const { face } = me()
  $('face-card').hidden = !room.hasTruth
  $('face-preview').hidden = !face
  if (face) $('face-preview').src = `faces/${face}`
  $('face-label').textContent = face ? 'Change photo' : 'Add a photo'
  $('remove-face').hidden = !face
  $('start').hidden = !host
  $('start').disabled = missing > 0
  $('lobby-hint').textContent = missing > 0 ? `Invite ${missing} more${!host || hasBot() ? '' : missing > 1 ? `, or ${missing - 1} and add a bot,` : ' or add a bot'} to play.`
    : host ? 'Press Start when everyone is here.' : `Waiting for ${hostName()} to start.`
}

function renderGame(changed) {
  const { phase, host, myAnswer, hasTruth } = room
  $('round').textContent = `Round ${room.round} of ${room.settings.rounds}`
  $('question').textContent = room.question
  $('answer-form').hidden = phase !== 'WRITING'
  $('answer-label').textContent = hasTruth ? 'Your fake answer' : 'Your answer'
  $('submit-answer').textContent = myAnswer ? 'Change answer' : 'Send answer'
  $('submit-answer').className = myAnswer ? 'secondary' : ''
  $('instruction').textContent = instruction()
  if (phase !== 'REVEAL') {
    // The buttons stay, or a click is lost when somebody else votes at the same time.
    if (changed) {
      $('options').replaceChildren(...room.options.map(votingOption))
      $('options').className = 'arriving'
      if (phase === 'VOTING') shuffle(room.options.length)
    }
    for (const button of $('options').querySelectorAll('button')) {
      button.setAttribute('aria-pressed', Number(button.dataset.option) === room.myVote)
    }
  } else if (changed) {
    reveal()
  }

  const last = room.round === room.settings.rounds
  $('advance').hidden = !host || phase !== 'REVEAL' || revealing
  $('advance').textContent = last ? 'See who won' : 'Next question'

  if (changed) {
    lastSecond = null
    sentAtEnd = false
    $('question').classList.toggle('arriving', phase === 'WRITING')
    if (phase === 'WRITING') $('answer').value = myAnswer || ''
    $('question').focus({ preventScroll: true })
    window.scrollTo(0, 0)
  }
  renderTimer()
}

function instruction() {
  const { phase, myAnswer, myVote, canVote, hasTruth, host } = room
  if (phase === 'WRITING') {
    if (myAnswer) return `You wrote "${myAnswer}". ${waitingFor()}.`
    return hasTruth ? 'Make up an answer the others will believe. You get 1 point for everyone who picks it.'
      : 'Write something the others will like. You get 1 point for every vote.'
  }
  if (phase === 'VOTING') {
    if (!canVote) return `${waitingFor()}.`
    if (myVote !== null) return `${waitingFor()}. You can still change your mind.`
    return hasTruth ? 'Which one is true? Find it for 2 points.' : 'Which one do you like best?'
  }
  if (revealing) return hasTruth ? 'Who fooled whom?' : 'Whose was the best?'
  return `${outcome().text} You got ${points(me().gained)}.${host ? '' : ` ${hostName()} will continue.`}`
}

function votingOption(option) {
  const item = element('li')
  const button = element('button', 'option', option.text)
  button.dataset.option = option.id
  button.disabled = option.mine
  if (option.mine) button.append(element('small', '', 'Your answer'))
  item.append(button)
  return item
}

const list = names => names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`

const wait = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds))

/**
 * Turns over the answers on the table. First those nobody picked, then the others one by one, and
 * the truth or the best at the end. The list next to it fills up at the same time.
 */
async function reveal() {
  const run = revealRun
  const stopped = async milliseconds => {
    await wait(milliseconds)
    return run !== revealRun
  }
  const { options, question, hasTruth } = room
  const items = new Map(options.map(option => [option, element('li', 'option', option.text)]))
  $('options').className = ''
  $('options').replaceChildren(...items.values())

  const fakes = options.filter(option => !option.truth)
  const picked = fakes.filter(option => option.voters.length).sort((a, b) => a.voters.length - b.voters.length)
  const unpicked = fakes.filter(option => !option.voters.length)
  const most = picked.at(-1)?.voters.length
  const truth = options.find(option => option.truth)
  const featured = picked.splice(-FEATURED)
  const exposeAll = group => {
    group.forEach(option => expose(option, items.get(option)))
    drawTable()
  }

  if (await stopped(700)) return
  if (unpicked.length) {
    const texts = unpicked.map(option => option.text)
    showCard({ caption: hasTruth ? 'Nobody fell for' : 'No votes for', lines: texts.length > 3 ? [...texts.slice(0, 2), `and ${texts.length - 2} more`] : texts })
    play('flip')
    exposeAll(unpicked)
    if (await stopped(1900)) return
  }
  while (picked.length) {
    const group = picked.splice(0, TOGETHER)
    showCard({ caption: hasTruth ? 'These fooled somebody' : 'These got votes', lines: group.map(option => option.text) })
    play('boing')
    exposeAll(group)
    if (await stopped(2300)) return
  }
  for (const option of featured) {
    const { text, authors, voters } = option
    const best = !hasTruth && voters.length === most
    lookAt(null)
    showCard({ caption: question, text })
    play('flip')
    if (await stopped(800)) return
    addTokens(voters)
    play('slide')
    if (await stopped(800)) return
    stamp(`${hasTruth ? 'Fake, by' : best ? '👑 Best, by' : 'By'} ${who(authors)}`, hasTruth ? 'fake' : best ? 'winner' : '')
    play('stamp')
    exposeAll([option])
    lookAt(authors[0])
    if (await stopped(250)) return
    play(hasTruth ? 'boing' : best ? 'truth' : 'pick')
    if (await stopped(1500)) return
  }
  lookAt(null)
  if (truth) {
    darken(true)
    showCard({ caption: question, text: '?', kind: 'mystery' })
    items.get(truth).classList.add('suspense')
    play('drumroll')
    if (await stopped(DRUMROLL)) return
    darken(false)
    showCard({ caption: question, text: truth.text, kind: 'true' })
    items.get(truth).classList.remove('suspense')
    stamp('The truth!', 'real')
    addTokens(truth.voters)
    play('truth')
    exposeAll([truth])
    $('announcement').textContent = `The truth was: ${truth.text}.`
    if (await stopped(TRUTH_PAUSE)) return
  }
  finishReveal()
}

const who = names => list(names.map(name => name === me().name ? 'you' : name))
const plus = (n, names) => `(+${n}${names.length > 1 ? ' each' : ''})`

function expose(option, item) {
  const { authors, voters, truth } = option
  const fans = voters.length
  if (truth) {
    react(voters, 'found')
    item.classList.add('truth')
    item.append(element('small', '', fans ? `✅ The truth! Found by ${who(voters)} ${plus(2, voters)}` : '✅ The truth! Nobody found it'))
    return
  }
  const gained = fans ? ` ${plus(fans, authors)}` : ''
  if (room.hasTruth) {
    react(voters, 'fooled')
    if (fans) react(authors, 'fooling')
    item.classList.add(fans ? 'caught' : 'exposed')
    item.append(element('small', '', `✍️ Made up by ${who(authors)}${gained}`))
    if (fans) item.append(element('small', '', `😂 Fooled ${who(voters)}`))
  } else {
    if (fans) react(authors, 'loved')
    item.classList.add(fans && fans === Math.max(...room.options.map(each => each.voters.length)) ? 'best' : 'exposed')
    item.append(element('small', '', `✍️ By ${who(authors)}${gained}`))
    if (fans) item.append(element('small', '', `❤️ ${who(voters)}`))
  }
}

function outcome() {
  const fans = room.options.find(option => option.mine)?.voters ?? []
  const pick = room.options.find(option => option.id === room.myVote)
  if (!room.myAnswer && !pick) return { emoji: '🪑', text: 'You sat this round out.' }
  if (room.options.every(option => !option.voters.length)) return { emoji: '🦗', text: 'There were no votes this time.' }
  if (!room.hasTruth) {
    return fans.length ? { emoji: '👏', text: `${list(fans)} loved your answer!`, happy: true }
      : { emoji: '🦗', text: 'No votes for you this time.' }
  }
  if (pick?.truth) {
    return fans.length ? { emoji: '🤯', text: `You found the truth and fooled ${list(fans)}!`, happy: true }
      : { emoji: '🎯', text: 'You found the truth!', happy: true }
  }
  const foolers = pick ? list(pick.authors) : ''
  if (fans.length) {
    return { emoji: '😈', text: `You fooled ${list(fans)}!${pick ? ` But ${foolers} fooled you.` : ''}`, happy: true }
  }
  return pick ? { emoji: '🤡', text: `${foolers} fooled you!` } : { emoji: '🦗', text: 'Nobody fell for you this time.' }
}

function finishReveal() {
  revealing = false
  const { emoji, text, happy } = outcome()
  const pick = room.options.find(option => option.id === room.myVote)
  const foolers = room.hasTruth && pick && !pick.truth ? pick.authors : []
  splash(emoji, text, room.players.filter(player => player.face && foolers.includes(player.name)).map(faceUrl))
  if (happy) confetti()
  else if (room.hasTruth && room.myVote !== null) play('fooled')
  render()
}

function renderFinished(changed) {
  const { ranking } = room
  const winners = ranking.filter(player => player.score === ranking[0].score).map(player => player.name)
  $('winner').textContent = winners.length === 1 ? `${winners[0]} wins!` : `A tie between ${list(winners)}!`
  $('again').hidden = !room.host
  $('finished-hint').hidden = room.host
  $('finished-hint').textContent = `Waiting for ${hostName()} to start again.`
  $('podium').replaceChildren(...ranking.slice(0, 3).map(player => {
    const place = ranking.filter(other => other.score > player.score).length
    const item = element('li', `place-${place + 1}`)
    item.append(element('span', 'avatar', avatar(player)), element('strong', '', player.name),
      element('span', '', `${['🥇', '🥈', '🥉'][place]} ${points(player.score)}`))
    return item
  }))
  if (changed) {
    $('winner').focus()
    confetti(200)
  }
}

function renderTimer() {
  const seconds = deadline === null ? null : Math.max(0, Math.ceil((deadline - performance.now()) / 1000))
  $('timer').textContent = seconds === null ? '' : `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
  $('timer').classList.toggle('urgent', seconds !== null && seconds <= URGENT_SECONDS)
  const waitingForMe = room?.phase === 'WRITING' ? !room.myAnswer : room?.canVote && room.myVote === null
  if (seconds !== lastSecond && seconds && seconds <= TICKING_SECONDS && waitingForMe) play('tick')
  if (seconds !== lastSecond && seconds === URGENT_SECONDS && waitingForMe) $('announcement').textContent = `${URGENT_SECONDS} seconds left.`
  lastSecond = seconds
  // Better an unfinished answer than none.
  if (room?.phase === 'WRITING' && seconds !== null && deadline - performance.now() < SEND_BEFORE_END && !sentAtEnd && !room.myAnswer && $('answer').value.trim()) {
    sentAtEnd = true
    send('answer', { text: $('answer').value })
  }
}

let toastTimeout = null
function toast(text, stay = false) {
  clearTimeout(toastTimeout)
  $('toast').textContent = text
  $('toast').hidden = false
  if (!stay) toastTimeout = setTimeout(() => { $('toast').hidden = true }, 5000)
}

// Input

/** A second click would only show an error. */
function once(button) {
  button.disabled = true
  setTimeout(() => {
    button.disabled = false
    if (room?.phase === 'LOBBY') renderLobby()
  }, 1000)
}

function enter(type) {
  const name = $('name').value.trim()
  if (!name) {
    $('name').focus()
    return toast('Enter your name.')
  }
  save('localStorage', NAME_KEY, name)
  seatName = name
  send(type, { name, code: $('code').value })
}

$('join-form').addEventListener('submit', event => {
  event.preventDefault()
  if ($('code').value.trim()) return enter('join')
  $('code').focus()
  toast('Enter the room code, or create a new room.')
})
$('create').addEventListener('click', () => {
  once($('create'))
  enter('create')
})

$('leave').addEventListener('click', () => {
  if (room.phase === 'LOBBY' || confirm('Leave the game? You will lose your points.')) send('leave')
})

$('share').addEventListener('click', async () => {
  const url = window.location.href
  try {
    if (navigator.share) return await navigator.share({ title: 'Just Kidding!', text: 'Join my game of Just Kidding! Make up fake answers and fool your friends.', url })
    await navigator.clipboard.writeText(url)
    toast('Invite link copied. Send it to your friends.')
  } catch (e) {
    if (e.name !== 'AbortError') toast(`Share this link: ${url}`)
  }
})

$('settings').addEventListener('submit', event => event.preventDefault())
$('settings').addEventListener('change', () => send('settings', {
  settings: { packId: $('pack').value, rounds: Number($('rounds').value), writingSeconds: Number($('seconds').value) },
}))
// Kept, so that the browser doesn't load them again when they are needed.
const loadedFaces = new Map()
function preloadFaces() {
  for (const player of room.players) {
    if (!player.face || loadedFaces.has(player.face)) continue
    const image = new Image()
    image.src = faceUrl(player)
    loadedFaces.set(player.face, image)
  }
}

/** The middle of the photo as a small JPEG, which also leaves out where it was taken. */
async function shrink(file) {
  const photo = await createImageBitmap(file)
  const side = Math.min(photo.width, photo.height)
  const canvas = element('canvas')
  canvas.width = canvas.height = FACE_SIZE
  const drawing = canvas.getContext('2d')
  drawing.fillStyle = '#fff'
  drawing.fillRect(0, 0, FACE_SIZE, FACE_SIZE)
  drawing.drawImage(photo, (photo.width - side) / 2, (photo.height - side) / 2, side, side, 0, 0, FACE_SIZE, FACE_SIZE)
  return new Promise(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.8))
}

async function sendFace(method, body) {
  try {
    const response = await fetch('face', { method, body, headers: { 'X-Seat-Token': seatToken } })
    if (!response.ok) toast(response.status === 400 ? await response.text() : 'That photo could not be saved.')
  } catch (e) {
    toast('No connection. Try again.')
  }
}

$('face-file').addEventListener('change', async () => {
  const [file] = $('face-file').files
  $('face-file').value = ''
  if (!file) return
  let photo
  try {
    photo = await shrink(file)
  } catch (e) {
    return toast('Your browser cannot open that photo. Try another one.')
  }
  await sendFace('PUT', photo)
})
$('remove-face').addEventListener('click', () => sendFace('DELETE'))
$('toggle-bot').addEventListener('click', () => send(hasBot() ? 'removeBot' : 'addBot'))
$('start').addEventListener('click', () => {
  once($('start'))
  send('start')
})

$('answer-form').addEventListener('submit', event => {
  event.preventDefault()
  send('answer', { text: $('answer').value })
})
$('options').addEventListener('click', event => {
  const button = event.target.closest('button')
  if (button) send('vote', { option: Number(button.dataset.option) })
})
for (const id of ['advance', 'again']) {
  $(id).addEventListener('click', () => send('advance', { round: room.round, phase: room.phase }))
}

for (const type of ['pointerup', 'keydown']) document.addEventListener(type, unlock)
for (const kind of ['music', 'sounds']) {
  const show = on => {
    enable(kind, on)
    $(kind).setAttribute('aria-pressed', on)
    if (kind === 'sounds') $(kind).textContent = on ? '🔊' : '🔇'
  }
  $(kind).addEventListener('click', () => {
    const on = $(kind).getAttribute('aria-pressed') !== 'true'
    save('localStorage', `justkidding.${kind}`, on)
    show(on)
  })
  show(load('localStorage', `justkidding.${kind}`) ?? true)
}

document.addEventListener('visibilitychange', () => { if (!document.hidden) checkConnection() })
// Browsers can keep a page that was left, and then the others would wait for it.
window.addEventListener('pagehide', disconnect)
window.addEventListener('pageshow', event => { if (event.persisted && !replaced && !socket) connect() })
window.addEventListener('hashchange', () => {
  if (room) return
  $('code').value = invitedTo()
  joinFailed = false
  renderHome()
})
setInterval(() => {
  checkConnection()
  renderTimer()
}, 500)

$('name').value = load('localStorage', NAME_KEY) || ''
$('code').value = invitedTo()
renderHome()
if (invitedTo()) $('name').focus()
connect()
