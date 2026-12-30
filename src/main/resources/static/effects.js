import { $, calm, photo } from './dom.js'

const COLORS = ['#ffd23f', '#ff5d8f', '#3bceac', '#4ea8ff', '#ff9f1c', '#c77dff']

export function confetti(count = 90) {
  if (calm.matches || document.hidden) return
  for (let i = 0; i < count; i++) {
    const piece = document.createElement('i')
    piece.className = 'confetti'
    piece.style.left = `${Math.random() * 100}vw`
    piece.style.background = COLORS[i % COLORS.length]
    document.body.append(piece)
    const drift = (Math.random() - 0.5) * 200
    piece.animate([
      { transform: 'translate(0, -5vh)' },
      { transform: `translate(${drift}px, 105vh) rotate(${Math.random() * 1440 - 720}deg)` },
    ], { duration: 1800 + Math.random() * 1800, delay: Math.random() * 500, easing: 'cubic-bezier(.2, .4, .7, 1)', fill: 'both' })
      .onfinish = () => piece.remove()
  }
}

let splashTimeout = null
/** A big message over the page. Say the same on the page itself, for screen readers. */
export function splash(emoji, text, photos = []) {
  const node = $('splash')
  node.className = photos.length ? 'full' : ''
  clearTimeout(splashTimeout)
  node.firstElementChild.replaceChildren(...photos.length ? photos.slice(0, 3).map(url => photo(url, emoji)) : [emoji])
  node.lastElementChild.textContent = text
  node.hidden = false
  splashTimeout = setTimeout(hideSplash, 3200)
}

export function hideSplash() {
  $('splash').hidden = true
}
