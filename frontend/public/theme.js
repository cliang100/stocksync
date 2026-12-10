// Sets the theme before the first paint so dark mode doesn't flash light. A file, not an
// inline script, because the CSP only allows scripts from 'self'.
const saved = localStorage.getItem('theme')
document.documentElement.dataset.theme =
  saved === 'light' || saved === 'dark' ? saved : matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
