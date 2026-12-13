// ShareLink.ts: mã hoá bố cục vào link chia sẻ rồi đọc lại phải ra đúng cấu hình và bố cục; link hỏng thì báo lỗi.
import { describe, expect, it } from 'vitest'
import { UserError } from '../src/Errors.ts'
import { resultKey, validateInput } from '../src/Model.ts'
import { sampleLayout } from '../src/Planner.ts'
import { parseShareHash, shareHash } from '../src/ShareLink.ts'
import { defaultInput } from './helpers.ts'

describe('ShareLink', () => {
  it('đọc lại đúng bố cục và cấu hình, màn RA là màn thấp nhất cấu hình cần', () => {
    for (const input of [defaultInput(6), defaultInput(6, 15), defaultInput(10)]) {
      const layout = sampleLayout(resultKey(input))!
      const shared = parseShareHash(shareHash(input.baseLevel, layout))!
      expect(shared.layout).toEqual(layout)
      expect(resultKey(shared.input)).toBe(resultKey(input))
      expect(shared.input.stage).toBe(input.stage)
      expect(validateInput(shared.input)).toEqual([])
    }
  })

  it('link của bố cục cấp 10 ngắn hơn 600 ký tự', () => {
    const input = defaultInput(10)
    expect(shareHash(10, sampleLayout(resultKey(input))!).length).toBeLessThan(600)
  })

  it('hash không phải link chia sẻ thì trả về null, link hỏng thì ném share-link-invalid', () => {
    expect(parseShareHash('')).toBeNull()
    expect(parseShareHash('#other')).toBeNull()
    const hash = shareHash(6, sampleLayout(resultKey(defaultInput(6)))!)
    // Lần lượt: sai base64, thiếu byte, thừa byte, sai version, cấp căn cứ 1 (trang chỉ có cấp 2 tới 12).
    const broken = [
      '#layout=@@@',
      hash.slice(0, -4),
      hash + 'AA',
      '#layout=' + btoa(String.fromCharCode(2, 6, 0, 0, 0, 0)),
      '#layout=' + btoa(String.fromCharCode(1, 1, 0, 0, 0, 0)),
    ]
    for (const h of broken) {
      expect(() => parseShareHash(h)).toThrow(UserError)
      expect(() => parseShareHash(h)).toThrow('share-link-invalid')
    }
  })
})
