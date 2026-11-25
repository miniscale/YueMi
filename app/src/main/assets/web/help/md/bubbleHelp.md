# 段评气泡管理帮助

段评气泡用于把书源规则里的 `dp` 图片转成原生 SVG 气泡，支持自定义 SVG 模板和日夜间配色。

---

## 接入格式

在书源规则中使用以下 `img` 标签格式：

```
<img src="dp:12,{"pclick":"...","status":"normal"}">
```

正文规则的章节标题（`ruleContent.title`）也支持在返回的标题文字后直接附加 `dp:` 地址，沿用标题图片格式，无需包裹 `img` 标签：

```
第一章 示例标题dp:12,{"pclick":"...","status":"emphasis"}
```

标题气泡与正文气泡使用相同的气泡包、缩放和日夜间配色；标题分段时，气泡只附加在首行。开启「dp 协议气泡」即可生效，无需开启「强制软件气泡」。

### 参数说明

| 参数 | 说明 |
|------|------|
| `dp:` 后的数字 | 段评数量，会替换 SVG 模板中的 `${num}` 占位符 |
| `status` | 可选。`normal` 使用常规色，`emphasis` 使用强调色；不写时默认 `normal` |
| `displayText` | 可选。覆盖气泡显示文本，未提供时使用数量 |
| `displayColor` | 可选。覆盖当前气泡的颜色，例如 `#ff6600` |
| `pclick` / `click` | 可选。点击气泡时执行的脚本，优先使用非空的 `pclick` |

---

## SVG 模板

SVG 模板支持两个占位符：

| 占位符 | 含义 |
|--------|------|
| `${color}` | 气泡颜色，根据日夜间模式和 `status` 自动替换 |
| `${num}` | 段评数量，来自 `dp:` 后的数字 |

### 默认模板示例

```xml
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
  <path d="M44 48 Q48 48 48 44 L48 20 Q16 16 20 16 L20 16 Q16 16 16 20 L16 24 S16 28 10 30 Q6 32 10 34 Q16 36 16 38 L16 44 Q16 48 20 48 Z"
        fill="none" stroke="${color}" stroke-width="3.2"
        stroke-linejoin="round" stroke-linecap="round"/>
  <text x="32" y="32" dy=".35em" text-anchor="middle"
        font-family="sans-serif" font-size="15" font-weight="600"
        fill="${color}">${num}</text>
</svg>
```

---

## 配色说明

每个气泡包包含四组颜色配置：

| 配置项 | 含义 |
|--------|------|
| 日间常规色 | 日间模式下 `status="normal"` 时使用的颜色 |
| 日间强调色 | 日间模式下 `status="emphasis"` 时使用的颜色 |
| 夜间常规色 | 夜间模式下 `status="normal"` 时使用的颜色 |
| 夜间强调色 | 夜间模式下 `status="emphasis"` 时使用的颜色 |

---

## 操作说明

- **内置气泡**：只读，不可编辑或删除，可直接应用。
- **自定义气泡**：点击「添加」可手动创建，支持编辑 SVG 模板、缩放比例和配色。
- **导入 Zip**：点击「添加」→「导入 Zip」可从 zip 文件导入气泡包（zip 中需包含 `bubble.json` 配置文件）。
- **缩放比例**：范围 0.5 ~ 1.5，用于调整气泡整体大小。
- **应用**：点击列表项或「应用」按钮切换当前使用的气泡包。

---

## 原生评论卡片（nativeCard v1）

「原生评论卡片」开关默认开启，独立于 dp 协议气泡及强制软件气泡。书源需提供原 SVG 图片及 `nativeCard` 数据；没有元数据的旧卡片仍显示原 SVG。

图片地址沿用现有尾部选项格式：

```text
<img src="data:image/svg+xml;base64,<原SVG>,{"style":"full","click":"showBrowser(12)","nativeCard":"<UTF-8 JSON 的 Base64>"}">
```

解码后的数据必须包含 `v: 1` 与 `kind`：

| kind | 数据字段 |
|------|----------|
| `godReview` / `authorReview` | `text`、字符串 `paragraphId` |
| `authorSay` | `authorName`、`avatarUrl`、`text`、`groups`、`replyCount`、`footer` |
| `chapterSay` | `totalCount`、`reviews`（最多前三条） |

群数据字段为 `name/tips/number/actionUrl`；评论字段为 `userName/text/createTime/agreeAmount`。文本、ID、群号与时间使用字符串，计数使用非负整数，空字段需显式提供空字符串或空数组。元数据只传数据，不能执行脚本或自动加载链接。

- 原生卡片使用当前阅读字体、字号及背景/文字配色，整卡点击仍执行原 `click`（非空 `pclick` 优先），遵守图片点击设置。
- 作家说及本章说完整测量；超过一页可用高度时回退原 SVG，不裁切、不静默省略全文。神评仍为单行摘要。
- 首版头像使用固定初字占位，不增加网络请求；群链接和点赞暂不提供独立按钮，仍使用原评论入口。
- 关闭开关、未知版本、损坏或超限数据时回退原 SVG。卡片不能被强制转换成数字气泡。
- 原 SVG 文件仍保留在图片缓存中，供预览、保存及导出使用；这些场景显示原 SVG，不是原生模板截图。
- 卡片文字不计入正文字数、朗读与正文段落编号。
- 接入脚本更新后，已缓存的章节不会自动添加元数据；需刷新对应章节内容。
