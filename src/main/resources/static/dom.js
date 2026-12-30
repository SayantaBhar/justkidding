export const $ = id => document.getElementById(id)

export const calm = window.matchMedia('(prefers-reduced-motion: reduce)')

export function element(tag, className, text) {
  const node = document.createElement(tag)
  if (className) node.className = className
  if (text !== undefined) node.textContent = text
  return node
}

/** Movement that only looks nice. Nothing may depend on it. */
export function move(node, frames, options) {
  if (!calm.matches && !document.hidden) node.animate(frames, options)
}

/** An image that shows the emoji instead if it can't be loaded. */
export function photo(url, emoji) {
  const image = new Image()
  image.alt = ''
  image.onerror = () => image.replaceWith(emoji)
  image.src = url
  return image
}
