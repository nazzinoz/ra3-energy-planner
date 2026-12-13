// I18n.ts: errorText dịch mã lỗi kèm số liệu ra câu theo ngôn ngữ đang chọn, ở cả tiếng Việt lẫn tiếng Anh.
import { afterEach, describe, expect, it } from 'vitest'
import { UserError } from '../src/Errors.ts'
import { errorText, lang } from '../src/I18n.ts'
import { BUILDING_BY_ID } from '../src/Model.ts'
import { StorageFull } from '../src/Storage.ts'

const wood = BUILDING_BY_ID.get('wood')!.name
const invalid = new UserError('input-invalid', {
  errors: [
    { code: 'stage-required', baseLevel: 6, requiredStage: 10 },
    { code: 'over-limit', building: 'wood', total: 9, limit: 8, baseLevel: 6 },
  ],
})

describe('errorText', () => {
  const initial = lang.value
  afterEach(() => {
    lang.value = initial
  })

  it('tiếng Việt', () => {
    lang.value = 'vi'
    expect(errorText(invalid)).toBe(`Căn cứ cấp 6 cần đã qua RA-10\n${wood}: 9 cái, vượt giới hạn 8 của căn cứ cấp 6`)
    expect(errorText(new UserError('layout-missing-int', { key: 'x' }))).toBe('Bố cục thiếu số nguyên x')
    expect(errorText(new StorageFull(1.5 * 1024 * 1024))).toBe('Vượt giới hạn 50 MB, cần giải phóng thêm 1,5 MB')
  })

  it('tiếng Anh', () => {
    lang.value = 'en'
    expect(errorText(invalid)).toBe(`Base level 6 requires clearing RA-10\n${wood}: 9 placed, over the limit of 8 for base level 6`)
    expect(errorText(new UserError('layout-missing-int', { key: 'x' }))).toBe('The layout is missing the integer x')
    expect(errorText(new StorageFull(1.5 * 1024 * 1024))).toBe('Over the 50 MB limit, 1.5 MB more must be freed')
  })
})
