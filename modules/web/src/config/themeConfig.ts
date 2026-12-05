import body_0 from '../assets/imgs/themes/body_0.png'
import content_0 from '../assets/imgs/themes/content_0.png'
import popup_0 from '../assets/imgs/themes/popup_0.png'
import body_1 from '../assets/imgs/themes/body_1.png'
import content_1 from '../assets/imgs/themes/content_1.png'
import popup_1 from '../assets/imgs/themes/popup_1.png'
import body_2 from '../assets/imgs/themes/body_2.png'
import content_2 from '../assets/imgs/themes/content_2.png'
import popup_2 from '../assets/imgs/themes/popup_2.png'
import body_3 from '../assets/imgs/themes/body_3.png'
import content_3 from '../assets/imgs/themes/content_3.png'
import popup_3 from '../assets/imgs/themes/popup_3.png'
import body_5 from '../assets/imgs/themes/body_5.png'
import content_5 from '../assets/imgs/themes/content_5.png'
import popup_5 from '../assets/imgs/themes/popup_5.png'
import body_6 from '../assets/imgs/themes/body_6.png'
import content_6 from '../assets/imgs/themes/content_6.png'
import popup_6 from '../assets/imgs/themes/popup_6.png'
const settings = {
  themes: [
    {
      body: '#ede7da url(' + body_0 + ') repeat',
      content: '#ede7da url(' + content_0 + ') repeat',
      popup: '#ede7da url(' + popup_0 + ') repeat',
    },
    {
      body: '#ede7da url(' + body_1 + ') repeat',
      content: '#ede7da url(' + content_1 + ') repeat',
      popup: '#ede7da url(' + popup_1 + ') repeat',
    },
    {
      body: '#ede7da url(' + body_2 + ') repeat',
      content: '#ede7da url(' + content_2 + ') repeat',
      popup: '#ede7da url(' + popup_2 + ') repeat',
    },
    {
      body: '#ede7da url(' + body_3 + ') repeat',
      content: '#ede7da url(' + content_3 + ') repeat',
      popup: '#ede7da url(' + popup_3 + ') repeat',
    },
    {
      body: '#ebcece repeat',
      content: '#f5e4e4 repeat',
      popup: '#faeceb repeat',
    },
    {
      body: '#ede7da url(' + body_5 + ') repeat',
      content: '#ede7da url(' + content_5 + ') repeat',
      popup: '#ede7da url(' + popup_5 + ') repeat',
    },
    {
      body: '#ede7da url(' + body_6 + ') repeat',
      content: '#ede7da url(' + content_6 + ') repeat',
      popup: '#ede7da url(' + popup_6 + ') repeat',
    },
  ],
  fonts: [
    'Microsoft YaHei, PingFangSC-Regular, HelveticaNeue-Light, Helvetica Neue Light, sans-serif',

    'PingFangSC-Regular, -apple-system, Simsun',

    'Kaiti',
  ],
}
type ReadingThemeConfig = { theme: number; customTheme?: { background: string; text: string } }

/** 阅读正文、设置与段评共用同一配色；预置主题保留纹理。 */
export const resolveReadingTheme = (config: ReadingThemeConfig) => {
  const custom = config.theme === 7
  const background = config.customTheme?.background || '#faf5eb'
  const text = custom ? config.customTheme?.text || '#262626' : config.theme === 6 ? '#b8b8b8' : '#262626'
  const rgb = background.match(/^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})?$/i)
  // 半透明底色按纸白底合成亮度，避免透明黑仍选择夜间控件。
  const alpha = rgb?.[4] ? Number.parseInt(rgb[4], 16) / 255 : 1
  const brightness = rgb
    ? (Number.parseInt(rgb[1], 16) * 299 + Number.parseInt(rgb[2], 16) * 587 + Number.parseInt(rgb[3], 16) * 114) / 1000
    : 255
  const isNight = custom
    ? brightness * alpha + 245.355 * (1 - alpha) < 128
    : config.theme === 6
  const preset = settings.themes[config.theme] || settings.themes[0]
  const palette = custom ? { body: background, content: background, popup: background } : preset
  const surface = custom ? background : ['#faf5eb', '#f5eacc', '#e6f2e6', '#e4f1f5', '#faeceb', '#e0e0e0', '#252525'][config.theme] || '#faf5eb'
  return { ...palette, surface, text, isNight: !!isNight }
}

/** 在阅读容器内覆盖 Element Plus 变量，让浮层随当前主题实时更新。 */
export const readingThemeVariables = (theme: ReturnType<typeof resolveReadingTheme>) => ({
  '--el-bg-color': theme.surface,
  '--el-bg-color-overlay': theme.surface,
  '--el-fill-color-light': theme.isNight ? '#ffffff0d' : '#00000008',
  '--el-fill-color-blank': 'transparent',
  '--el-text-color-primary': theme.text,
  '--el-text-color-regular': theme.text,
  '--el-text-color-secondary': theme.text,
  '--el-border-color': theme.isNight ? '#ffffff33' : '#00000026',
  '--el-border-color-light': theme.isNight ? '#ffffff26' : '#0000001a',
  '--el-color-primary': theme.isNight ? '#8bbcff' : '#285e9e',
  '--el-color-primary-dark-2': theme.isNight ? '#8bbcff' : '#285e9e',
  '--el-color-primary-light-9': theme.isNight ? '#8bbcff26' : '#285e9e14',
})

export default settings
