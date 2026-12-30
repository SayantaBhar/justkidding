// All sounds and music are made here, so that there are no files to load.

const LOOK_AHEAD = 0.5
const MUSIC_VOLUME = 0.16
const SOUND_VOLUME = 0.4

// Notes are MIDI numbers. A tune plays its chords in a loop, eight steps each. The melody says
// which note of the chord to play at each step.
const TUNES = {
  party: { step: 0.15, chords: [[48, 60, 64, 67, 72], [45, 57, 60, 64, 69], [41, 57, 60, 65, 69], [43, 59, 62, 67, 71]], melody: [1, 3, 2, 4, 3, null, 2, 3], bass: [0, 3, 4], drums: true },
  thinking: { step: 0.24, chords: [[50, 62, 65, 69, 74], [46, 62, 65, 70, 74], [41, 60, 65, 69, 72], [48, 60, 64, 67, 72]], melody: [1, null, 3, null, 2, 4, null, null], bass: [0, 4], drums: false },
  tense: { step: 0.16, chords: [[45, 57, 60, 64, 69], [45, 57, 60, 65, 69], [50, 57, 62, 65, 69], [40, 56, 59, 64, 68]], melody: [1, 2, 3, 2, 4, 3, 2, 3], bass: [0, 2, 4, 6], drums: true },
}

let context = null
let musicOut = null
let soundOut = null
let tuneName = null
let tuneOut = null
let position = 0
let nextStepAt = 0
const enabled = { music: true, sounds: true }

const frequency = note => 440 * 2 ** ((note - 69) / 12)

function gain(volume, to) {
  const node = context.createGain()
  node.gain.value = volume
  node.connect(to)
  return node
}

/** Browsers only allow sound after a click or a key press. */
export function unlock() {
  if (!window.AudioContext || document.hidden) return
  if (!context) {
    context = new AudioContext()
    musicOut = gain(enabled.music ? MUSIC_VOLUME : 0, context.destination)
    soundOut = gain(enabled.sounds ? SOUND_VOLUME : 0, context.destination)
    startTune()
  }
  if (context.state === 'suspended') context.resume().catch(() => {})
}

export function enable(kind, on) {
  enabled[kind] = on
  if (!context) return
  const [out, volume] = kind === 'music' ? [musicOut, MUSIC_VOLUME] : [soundOut, SOUND_VOLUME]
  out.gain.setTargetAtTime(on ? volume : 0, context.currentTime, 0.03)
}

function tone(from, delay, length, { to = from, type = 'triangle', volume = 1, out = soundOut } = {}) {
  const start = context.currentTime + delay
  const oscillator = context.createOscillator()
  const envelope = gain(0, out)
  oscillator.type = type
  oscillator.frequency.setValueAtTime(from, start)
  oscillator.frequency.exponentialRampToValueAtTime(to, start + length)
  envelope.gain.setValueAtTime(0, start)
  envelope.gain.linearRampToValueAtTime(volume, start + 0.01)
  envelope.gain.exponentialRampToValueAtTime(0.001, start + length)
  oscillator.connect(envelope)
  oscillator.start(start)
  oscillator.stop(start + length)
}

let noiseBuffer = null
function hit(delay, length, volume, out = soundOut) {
  if (!noiseBuffer) {
    noiseBuffer = context.createBuffer(1, context.sampleRate / 2, context.sampleRate)
    const data = noiseBuffer.getChannelData(0)
    for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1
  }
  const start = context.currentTime + delay
  const source = context.createBufferSource()
  const envelope = gain(0, out)
  source.buffer = noiseBuffer
  envelope.gain.setValueAtTime(volume, start)
  envelope.gain.exponentialRampToValueAtTime(0.001, start + length)
  source.connect(envelope)
  source.start(start)
  source.stop(start + length)
}

const melody = (notes, step, length, options) =>
  notes.forEach((note, i) => tone(frequency(note), i * step, length, options))

const SOUNDS = {
  join: () => melody([72, 79], 0.09, 0.2),
  leave: () => melody([72, 65], 0.09, 0.2),
  send: () => tone(400, 0, 0.18, { to: 1100 }),
  pick: () => tone(700, 0, 0.1, { to: 900, type: 'square', volume: 0.3 }),
  round: () => melody([60, 64, 67, 72], 0.07, 0.25),
  vote: () => melody([67, 67, 74], 0.11, 0.2, { type: 'square', volume: 0.35 }),
  tick: () => tone(1200, 0, 0.06, { type: 'square', volume: 0.3 }),
  flip: () => tone(300, 0, 0.12, { to: 500 }),
  slide: () => hit(0, 0.12, 0.25),
  shuffle: () => { for (let i = 0; i < 9; i++) hit(0.1 + i * 0.09, 0.07, 0.25) },
  stamp: () => {
    tone(150, 0, 0.18, { to: 55, type: 'sine' })
    hit(0, 0.08, 0.4)
  },
  boing: () => [0, 0.14, 0.28].forEach((delay, i) => tone(180 + i * 60, delay, 0.16, { to: 520 - i * 90, type: 'sine' })),
  drumroll: () => { for (let i = 0; i < 24; i++) hit(i * 0.05, 0.06, 0.1 + i * 0.015) },
  truth: () => {
    hit(0, 0.4, 0.4)
    melody([72, 76, 79, 84], 0.08, 0.5)
  },
  fooled: () => [58, 57, 56, 51].forEach((note, i) =>
    tone(frequency(note), i * 0.22, i === 3 ? 0.7 : 0.22, { to: frequency(i === 3 ? note - 3 : note), type: 'sawtooth', volume: 0.4 })),
  win: () => {
    melody([67, 72, 76, 79], 0.13, 0.3, { type: 'square', volume: 0.35 })
    for (const note of [72, 76, 79, 84]) tone(frequency(note), 0.6, 1.1, { volume: 0.5 })
    hit(0.6, 0.5, 0.4)
  },
}

export function play(name) {
  if (enabled.sounds && context?.state === 'running') SOUNDS[name]()
}

/** Plays a tune until another one is chosen. Null is silence. */
export function music(name) {
  if (name === tuneName) return
  tuneName = name
  if (context) startTune()
}

function startTune() {
  tuneOut?.gain.setTargetAtTime(0, context.currentTime, 0.05)
  tuneOut = gain(1, musicOut)
  position = 0
  nextStepAt = context.currentTime + 0.1
}

function schedule() {
  const tune = TUNES[tuneName]
  if (!tune || context?.state !== 'running') return
  // After a pause there is no point in catching up.
  if (nextStepAt < context.currentTime) nextStepAt = context.currentTime + 0.05
  while (nextStepAt < context.currentTime + LOOK_AHEAD) {
    const delay = nextStepAt - context.currentTime
    const step = position % 8
    const chord = tune.chords[Math.floor(position / 8) % tune.chords.length]
    const note = tune.melody[step]
    if (note !== null) tone(frequency(chord[note]), delay, tune.step * 1.8, { volume: 0.6, out: tuneOut })
    if (tune.bass.includes(step)) tone(frequency(chord[0]), delay, tune.step * 2, { type: 'sine', out: tuneOut })
    if (tune.drums && step % 2) hit(delay, 0.04, 0.2, tuneOut)
    position++
    nextStepAt += tune.step
  }
}

setInterval(schedule, 100)
document.addEventListener('visibilitychange', () => {
  if (document.hidden) context?.suspend().catch(() => {})
  else if (context) unlock()
})
