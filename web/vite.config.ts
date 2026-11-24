import { defineConfig } from 'vite'

export default defineConfig({
  // Đường dẫn tương đối để bản build chạy được cả ở gốc domain lẫn ở một đường dẫn con, trên host nào cũng được.
  base: './',
  // data/, fixtures/ và layouts/ nằm ở thư mục cha, dùng chung với phần Kotlin.
  server: { fs: { allow: ['..'] } },
})
