// Chế độ màu của trang: theo hệ thống, sáng hay tối. Không có bản Kotlin. Theo hệ thống thì CSS tự đổi màu theo
// prefers-color-scheme; user chọn sáng hay tối thì lựa chọn được lưu vào localStorage và gắn lên <html> thành data-theme.
// Script đầu index.html đọc cùng khoá THEME_KEY để gắn data-theme trước khi trang hiện ra, nên trang không chớp sai màu.
import { effect, signal } from '@preact/signals'

export type Theme = 'system' | 'light' | 'dark'

const THEME_KEY = 'ra3-theme'

export const parseTheme = (saved: string | null): Theme => (saved === 'light' || saved === 'dark' ? saved : 'system')

function initialTheme(): Theme {
  try {
    return parseTheme(localStorage.getItem(THEME_KEY))
  } catch {
    // Trình duyệt chặn localStorage thì theo hệ thống.
    return 'system'
  }
}

export const theme = signal<Theme>(initialTheme())

export function setTheme(value: Theme) {
  theme.value = value
  try {
    if (value === 'system') localStorage.removeItem(THEME_KEY)
    else localStorage.setItem(THEME_KEY, value)
  } catch {
    // Không lưu được thì lần sau lại theo hệ thống.
  }
}

// Test chạy file này trên Node, nơi không có document.
effect(() => {
  if (typeof document === 'undefined') return
  if (theme.value === 'system') delete document.documentElement.dataset.theme
  else document.documentElement.dataset.theme = theme.value
})
