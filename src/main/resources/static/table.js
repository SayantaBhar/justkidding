// The room with the table: who sits where, what they do, and the card in the middle.

import { $, element, move, photo } from './dom.js'

const SHIRTS = ['#ff5d8f', '#4ea8ff', '#ff9f1c', '#3bceac', '#c77dff', '#e63946', '#f4d35e']
const AVATARS = ['🦊', '🐸', '🐼', '🦄', '🐙', '🐯', '🐧', '🦁', '🐨', '🐵', '🦉', '🐷', '🐲', '🦖', '🐳', '🐝', '🦩', '🐹', '🦝', '🐔']
const REACTIONS = {
  fooled: { emoji: '🤡', label: 'was fooled', lines: ['Wait, what?!', 'Oh no…', 'I believed it!', 'Seriously?!'] },
  fooling: { emoji: '😈', label: 'fooled somebody', lines: ['Got you!', 'Too easy!', 'Ha ha!', 'Gotcha!'] },
  found: { emoji: '🎯', label: 'found the truth', lines: ['Knew it!', 'Obviously.', 'Easy!'] },
  loved: { emoji: '😎', label: 'got votes', lines: ['Thank you!', 'I know.', 'Too kind!'] },
}
const MOVES = {
  fooled: [{ transform: 'none' }, { transform: 'translateY(14%) rotate(-9deg)', offset: 0.3 }, { transform: 'translateY(14%) rotate(9deg)', offset: 0.6 }, { transform: 'none' }],
  fooling: [{ transform: 'none' }, { transform: 'translateY(-22%) rotate(5deg)', offset: 0.25 }, { transform: 'none', offset: 0.5 }, { transform: 'translateY(-16%) rotate(-5deg)', offset: 0.75 }, { transform: 'none' }],
}
MOVES.found = MOVES.loved = MOVES.fooling
const MIDDLE = 51          // of the table, in percent from the top
const CARD_DISTANCE = 0.63
const SPEECH_TIME = 1900
const MANY_SPEAKERS = 3
const MOST_TOKENS = 8

export const avatar = player => player.bot ? '🤖' : AVATARS[(player.id - 1) % AVATARS.length]
export const faceUrl = player => `faces/${player.face}`

const seats = new Map()    // by player id
const badges = new Map()   // by player name, kinds of reactions in this round
let seatOrder = ''
let crowded = false
let round = 0

const spot = (angle, distance) => [50 + (crowded ? 43 : 38) * distance * Math.cos(angle), MIDDLE + 30 * distance * Math.sin(angle)]

function place(node, angle, distance) {
  const [x, y] = spot(angle, distance)
  node.style.left = `${x}%`
  node.style.top = `${y}%`
}

const isInFront = ({ angle }) => Math.sin(angle) >= -0.2

const sizeFor = count => count <= 5 ? 1 : count <= 8 ? 0.88 : count <= 12 ? 0.74 : 0.6

function createSeat(player) {
  const item = element('li')
  const person = element('div', 'person')
  const figure = element('div', 'figure')
  const body = element('span', 'body')
  const face = element('span', 'avatar', avatar(player))
  const status = element('span', 'status')
  const tag = element('div', 'tag')
  const shirt = player.bot ? '#8d99ae' : SHIRTS[(player.id - 1) % SHIRTS.length]
  person.setAttribute('aria-hidden', 'true')
  person.style.setProperty('--shirt', shirt)
  body.style.animationDelay = face.style.animationDelay = `${-player.id * 0.7}s`
  figure.append(body, face)
  person.append(element('span', 'chair'), figure, status)
  tag.append(element('strong'), element('small'), element('span', 'hidden-text'))
  item.append(person, tag)
  return { item, person, figure, face, status, tag, card: null, speech: null, photo: null, player }
}

/** Everyone sees themselves at the front. text is what is written on the table. */
export function renderTable(room, { scoreOf, revealing, text }) {
  const { players, you, phase } = room
  round = room.round
  crowded = players.length > 8
  const mine = players.findIndex(({ id }) => id === you)
  const seated = [...players.slice(mine), ...players.slice(0, mine)]
  const size = sizeFor(players.length)
  const table = $('table')
  table.style.height = `${22 + players.length * 0.75}rem`
  table.dataset.phase = phase
  table.classList.toggle('crowded', crowded)
  table.classList.toggle('packed', players.length > 12)

  for (const [id, seat] of seats) {
    // After a restart of the server, the same id can be somebody else.
    if (players.some(player => player.id === id && player.name === seat.player.name)) continue
    seat.item.remove()
    seats.delete(id)
  }
  seated.forEach((player, i) => {
    if (!seats.has(player.id)) seats.set(player.id, createSeat(player))
    updateSeat(seats.get(player.id), player, Math.PI * (0.5 + 2 * i / seated.length), size, room, { scoreOf, revealing })
  })
  const order = seated.map(({ id }) => id).join()
  if (order !== seatOrder) $('seats').append(...seated.map(({ id }) => seats.get(id).item))
  seatOrder = order

  $('table-text').firstElementChild.textContent = text[0]
  $('table-text').lastElementChild.textContent = text[1]
}

function updateSeat(seat, player, angle, size, room, { scoreOf, revealing }) {
  const { phase, you } = room
  const depth = Math.sin(angle)
  const scale = size * (0.98 + 0.15 * depth)
  const choosing = phase === 'WRITING' || phase === 'VOTING'
  const waiting = choosing && !player.done
  Object.assign(seat, { player, angle })
  for (const node of [seat.person, seat.tag]) node.style.setProperty('--size', scale)
  place(seat.person, angle, 1)
  place(seat.tag, angle, 1)
  // Those at the back sit behind the edge of the table.
  seat.person.style.zIndex = isInFront(seat) ? 3 : 1
  seat.item.className = [player.id === you && 'you', !player.connected && 'away', waiting && 'waiting', waiting && phase === 'WRITING' && 'writing', seat.speech && isInFront(seat) && 'speaking']
    .filter(Boolean).join(' ')

  const [name, score, state] = seat.tag.children
  name.textContent = (player.host && phase === 'LOBBY' ? '👑 ' : '') + (player.id === you ? 'You' : player.name)
  const total = scoreOf(player)
  const gained = phase === 'REVEAL' && !revealing && player.gained ? ` +${player.gained}` : ''
  score.textContent = phase === 'LOBBY' ? '' : `${total} ${total === 1 ? 'pt' : 'pts'}${gained}`
  score.classList.toggle('gained', !!gained)

  const kinds = [...badges.get(player.name) ?? []].map(kind => REACTIONS[kind])
  const [emoji, label] = kinds.length ? [kinds.map(each => each.emoji).join(''), kinds.map(each => each.label).join(', ')]
    : !player.connected ? ['💤', 'away']
    : choosing && player.done ? ['✅', 'ready']
    : waiting ? phase === 'WRITING' ? ['✍️', 'still writing'] : ['🤔', 'still choosing']
    : ['', '']
  seat.status.textContent = emoji
  seat.status.hidden = !emoji
  state.textContent = label

  const shown = player.face && badges.get(player.name)?.has('fooling') ? player.face : null
  if (shown !== seat.photo) {
    seat.photo = shown
    seat.face.replaceChildren(shown ? photo(faceUrl(player), avatar(player)) : avatar(player))
  }

  if (choosing && player.done && !seat.card) playCard(seat)
  else if (!(choosing && player.done) && seat.card) {
    seat.card.remove()
    seat.card = null
  }
  if (seat.card) place(seat.card, angle, CARD_DISTANCE)
}

/** How far it is from one spot on the table to another, for animations. */
function way([fromX, fromY], [toX, toY]) {
  const { width, height } = $('table').getBoundingClientRect()
  return `${(fromX - toX) / 100 * width}px ${(fromY - toY) / 100 * height}px`
}

function playCard(seat) {
  const card = seat.card = element('span', 'played', '?')
  card.setAttribute('aria-hidden', 'true')
  card.style.rotate = `${seat.player.id * 47 % 25 - 12}deg`
  seat.item.append(card)
  const start = way(spot(seat.angle, 0.95), spot(seat.angle, CARD_DISTANCE))
  move(card, [{ translate: start, rotate: '-70deg', opacity: 0.4 }, { translate: '0 0' }], { duration: 450, easing: 'cubic-bezier(.2, .8, .3, 1)' })
}

/** All answers are collected and mixed, so that nobody knows whose is whose. */
export function shuffle(count) {
  const starts = [...seats.values()].slice(0, Math.min(count, 8))
  starts.forEach((seat, i) => {
    const card = element('span', 'played shuffled', '?')
    $('table').append(card)
    move(card, [
      { translate: way(spot(seat.angle, CARD_DISTANCE), [50, MIDDLE]) },
      { translate: '0 0', offset: 0.4 },
      { translate: `${i % 2 ? 40 : -40}px ${i * 3 - 10}px`, rotate: `${i % 2 ? 20 : -20}deg`, offset: 0.6 },
      { translate: '0 0', offset: 0.75 },
      { translate: `${i % 2 ? -40 : 40}px 0`, rotate: `${i % 2 ? -20 : 20}deg`, offset: 0.9 },
      { translate: '0 0', opacity: 0 },
    ], { duration: 1100, easing: 'ease-in-out', fill: 'both' })
    setTimeout(() => card.remove(), 1100)
  })
}

// Reactions

const seatOf = name => [...seats.values()].find(({ player }) => player.name === name)

export function clearTable() {
  badges.clear()
  lookAt(null)
  for (const seat of seats.values()) {
    seat.speech?.remove()
    seat.speech = null
  }
  $('table-card').hidden = true
  $('table').classList.remove('dark')
}

/** Players act out what happened to them. Render the table afterwards for what stays. */
export function react(names, kind) {
  for (const name of names) {
    const seat = seatOf(name)
    if (!badges.has(name)) badges.set(name, new Set())
    badges.get(name).add(kind)
    if (!seat) continue
    move(seat.figure, MOVES[kind], { duration: 750, easing: 'ease-in-out' })
    if (names.length <= MANY_SPEAKERS && !crowded) say(seat, kind)
  }
}

function say(seat, kind) {
  if (seat.item.classList.contains('you')) return    // it would cover the card, and they know
  seat.speech?.remove()
  const { lines } = REACTIONS[kind]
  const right = Math.cos(seat.angle) > 0.2
  const speech = seat.speech = element('span', right ? 'speech right' : 'speech', lines[(seat.player.id + round) % lines.length])
  seat.person.append(speech)
  seat.item.classList.toggle('speaking', isInFront(seat))
  setTimeout(() => {
    speech.remove()
    if (seat.speech !== speech) return
    seat.speech = null
    seat.item.classList.remove('speaking')
  }, SPEECH_TIME)
}

/** Everyone turns to a player, or back to the table. */
export function lookAt(name) {
  const target = name && seatOf(name)
  for (const seat of seats.values()) {
    if (!target || seat === target) {
      seat.figure.style.rotate = seat.figure.style.translate = ''
      continue
    }
    const [fromX, fromY] = spot(seat.angle, 1)
    const [toX, toY] = spot(target.angle, 1)
    const distance = Math.hypot(toX - fromX, toY - fromY)
    seat.figure.style.rotate = `${(toX - fromX) / distance * 11}deg`
    seat.figure.style.translate = `${(toX - fromX) / distance * 5}px ${(toY - fromY) / distance * 4}px`
  }
}

// The card in the middle

/** Turns a card over. lines is for several answers at once. */
export function showCard({ caption, text = '', lines = [], kind = '' }) {
  const card = $('table-card')
  card.className = kind
  card.replaceChildren(element('small', '', caption))
  if (text) card.append(element('strong', text.length > 45 ? 'long' : '', text))
  for (const line of lines) card.append(element('span', 'line', line))
  card.append(element('div', 'tokens'))
  card.hidden = false
  move(card, [{ transform: 'translate(-50%, -50%) rotateY(90deg) scale(.8)' }, { transform: 'translate(-50%, -50%)' }], { duration: 350, easing: 'cubic-bezier(.3, 1.4, .6, 1)' })
}

/** Those who picked the answer move onto its card. */
export function addTokens(names) {
  const tokens = $('table-card').querySelector('.tokens')
  const table = $('table').getBoundingClientRect()
  for (const name of names.slice(0, MOST_TOKENS)) {
    const seat = seatOf(name)
    if (!seat) continue
    const token = element('span', 'token', avatar(seat.player))
    tokens.append(token)
    const to = token.getBoundingClientRect()
    const [x, y] = spot(seat.angle, 1)
    const start = `${table.left + x / 100 * table.width - to.left - to.width / 2}px ${table.top + y / 100 * table.height - to.top - to.height / 2}px`
    move(token, [{ translate: start, scale: 1.6 }, { translate: '0 0', scale: 1 }], { duration: 500, easing: 'cubic-bezier(.3, .9, .4, 1)' })
  }
  if (names.length > MOST_TOKENS) tokens.append(element('span', 'token', `+${names.length - MOST_TOKENS}`))
}

export function stamp(text, kind) {
  const mark = element('span', `stamp ${kind}`, text)
  $('table-card').append(mark)
  move(mark, [{ scale: 3, opacity: 0 }, { scale: 1, opacity: 1 }], { duration: 220, easing: 'ease-in' })
}

export const darken = dark => $('table').classList.toggle('dark', dark)
