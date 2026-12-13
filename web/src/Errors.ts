// Lỗi mà người dùng nhìn thấy trên trang. Không có bản Kotlin. Lỗi mang mã lỗi và số liệu, App.tsx dịch ra câu theo ngôn
// ngữ đang chọn; message chỉ là mã lỗi, dùng cho console và test.
import type { InputError } from './Model.ts'

export type UserErrorCode =
  | 'input-invalid'
  | 'layout-not-json'
  | 'import-not-json'
  | 'layout-missing-int'
  | 'layout-missing-array'
  | 'layout-missing-id'
  | 'seed-pieces-mismatch'
  | 'saved-result-missing'
  | 'layout-outside-board'
  | 'layout-changed'
  | 'layout-inactive'
  | 'layout-overlap'
  | 'share-link-invalid'
  | 'share-saved-better'

export interface UserErrorParams {
  // Tên trường bị thiếu khi đọc JSON bố cục.
  key?: string
  // Lỗi của cấu hình, khi mã lỗi là input-invalid.
  errors?: InputError[]
}

export class UserError extends Error {
  readonly code: UserErrorCode
  readonly params: UserErrorParams

  constructor(code: UserErrorCode, params: UserErrorParams = {}) {
    super(code)
    this.name = 'UserError'
    this.code = code
    this.params = params
  }
}
