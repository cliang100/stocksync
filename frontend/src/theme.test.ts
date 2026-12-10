import { expect, it } from 'vitest'
import { currentTheme, setTheme } from './theme'

it('switches the theme and remembers it', () => {
  setTheme('dark')
  expect(currentTheme()).toBe('dark')
  expect(localStorage.getItem('theme')).toBe('dark')
  setTheme('light')
  expect(document.documentElement.dataset.theme).toBe('light')
})
