/*!
 * HarfBuzz subset ABI usage adapted from subset-font 2.10.0.
 * Copyright (c) 2012, Andreas Lind Petersen. BSD-3-Clause.
 * See readingFontSubset.LICENSE for the complete notices.
 */

export const MAX_CARD_FONT_BYTES = 512 * 1024
export const MAX_FONT_BYTES = 24 * 1024 * 1024
export const MAX_CARD_CHARACTERS = 4096

/** 只对子集器直接支持的 sfnt 字体进行处理，并尊重字体自身的嵌入限制。 */
function checkFont(bytes) {
  if (!(bytes instanceof Uint8Array) || bytes.length < 12 || bytes.length > MAX_FONT_BYTES) throw new Error('字体文件大小无效')
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  const signature = view.getUint32(0)
  if (signature !== 0x00010000 && signature !== 0x4f54544f) throw new Error('该字体容器暂不支持卡片子集')
  const count = view.getUint16(4)
  if (!count || count > 128 || 12 + 16 * count > bytes.length) throw new Error('字体目录无效')
  let hasEmbeddingFlags = false
  for (let i = 0; i < count; i++) {
    const entry = 12 + 16 * i
    const offset = view.getUint32(entry + 8), length = view.getUint32(entry + 12)
    if (offset + length > bytes.length) throw new Error('字体表越界')
    if (view.getUint32(entry) === 0x4f532f32) {
      if (length < 10) throw new Error('字体嵌入标记无效')
      if (view.getUint16(offset + 8) & 0x0302) throw new Error('字体标记不允许此类子集嵌入')
      hasEmbeddingFlags = true
    }
  }
  if (!hasEmbeddingFlags) throw new Error('字体没有可核对的嵌入标记')
}

/**
 * 保留 hinting、复合字形及所有布局特性；每次调用由独立 Worker 的期限约束。
 * 输出超过单卡预算时失败关闭，不返回整字体或截断字体。
 */
export function subsetFontBytes(hb, bytes, text) {
  checkFont(bytes)
  const characters = new Set(text)
  if (!characters.size || characters.size > MAX_CARD_CHARACTERS) throw new Error('卡片字体字符集过大')
  let input = 0, pointer = 0, blob = 0, face = 0, subset = 0, result = 0
  try {
    input = hb.hb_subset_input_create_or_fail()
    pointer = hb.malloc(bytes.length)
    if (!input || !pointer) throw new Error('无法分配字体子集内存')
    new Uint8Array(hb.memory.buffer).set(bytes, pointer)
    blob = hb.hb_blob_create(pointer, bytes.length, 2, 0, 0)
    if (!blob) throw new Error('无法读取字体数据')
    face = hb.hb_face_create(blob, 0)
    if (!face) throw new Error('无法读取字体字面')
    const features = hb.hb_subset_input_set(input, 6)
    hb.hb_set_clear(features)
    hb.hb_set_invert(features)
    hb.hb_subset_input_set_flags(input, hb.hb_subset_input_get_flags(input) | 0x40)
    const unicodes = hb.hb_subset_input_unicode_set(input)
    for (const char of characters) hb.hb_set_add(unicodes, char.codePointAt(0))
    subset = hb.hb_subset_or_fail(face, input)
    if (!subset) throw new Error('字体子集生成失败')
    result = hb.hb_face_reference_blob(subset)
    if (!result) throw new Error('字体子集为空')
    const length = hb.hb_blob_get_length(result)
    if (!length || length > MAX_CARD_FONT_BYTES) throw new Error('卡片字体子集过大')
    const offset = hb.hb_blob_get_data(result, 0)
    // WASM 分配会增长内存；复制时重新取视图，不持有已经脱离的旧视图。
    return new Uint8Array(hb.memory.buffer, offset, length).slice()
  } finally {
    if (result) hb.hb_blob_destroy(result)
    if (subset) hb.hb_face_destroy(subset)
    if (face) hb.hb_face_destroy(face)
    if (blob) hb.hb_blob_destroy(blob)
    if (pointer) hb.free(pointer)
    if (input) hb.hb_subset_input_destroy(input)
  }
}
