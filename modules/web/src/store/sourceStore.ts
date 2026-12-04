import { defineStore } from 'pinia'
import {
  emptyBookSource,
  emptyRssSource,
  getSourceUniqueKey,
  convertSourcesToMap,
} from '@utils/souce'
import type { BookSoure, RssSource, Source } from '@/source'
import { normalizeSourceForEdit, createEditHistory, recordEdit, undoEdit, redoEdit } from '@/utils/sourceEdit.js'

const isBookSource = /bookSource/i.test(location.href)
const emptySource = isBookSource ? emptyBookSource : emptyRssSource

export const useSourceStore = defineStore('source', {
  state: () => {
    return {
      bookSources: shallowRef([] as BookSoure[]), // 缓存当前获取的书源列表
      rssSources: shallowRef([] as RssSource[]), // 临时存放所有订阅源
      savedSources: [] as Source[], // 批量保存到阅读app成功的源
      currentSource: JSON.parse(JSON.stringify(emptySource)) as Source, // 当前编辑的源
      currentTab: localStorage.getItem('tabName') || 'editTab',
      editTabSource: {} as Source, // 编辑页校验后的源对象，供 JSON 展示与应用编辑使用
      editTabValid: false,
      isDebuging: false,
      sourceEditError: '',
      editHistoryState: createEditHistory(emptySource),
    }
  },
  getters: {
    sources: (state): Source[] =>
      isBookSource ? state.bookSources : state.rssSources,
    sourcesMap: function (): Map<string, Source> {
      return convertSourcesToMap(this.sources)
    },
    savedSourcesMap: (state): Map<string, Source> =>
      convertSourcesToMap(state.savedSources),
    currentSourceUrl: state =>
      isBookSource
        ? (state.currentSource as BookSoure).bookSourceUrl
        : (state.currentSource as RssSource).sourceUrl,
    searchKey: (state): string =>
      isBookSource
        ? (state.currentSource as BookSoure)?.ruleSearch?.checkKeyWord || '我的'
        : '',
  },
  actions: {
    startDebug() {
      this.currentTab = 'editDebug'
      this.isDebuging = true
    },
    debugFinish() {
      this.isDebuging = false
    },

    // 将拉取的源列表写入本地状态。
    saveSources(data: Source[]) {
      if (isBookSource) {
        this.bookSources = markRaw(data) as BookSoure[]
      } else {
        this.rssSources = markRaw(data) as RssSource[]
      }
    },
    // 记录批量推送返回的成功源列表。
    setPushReturnSources(returnSoures: Source[]) {
      this.savedSources = returnSoures
    },
    // 从本地列表移除指定源对象。
    deleteSources(data: Source[]) {
      const sources: Source[] = isBookSource
        ? this.bookSources
        : this.rssSources
      data.forEach(source => {
        const index = sources.indexOf(source)
        if (index > -1) sources.splice(index, 1)
      })
    },
    // 优先保存实际提交的快照，避免等待响应期间切换源后误存当前编辑对象。
    saveCurrentSource(submitted?: Source) {
      const source = submitted ?? this.currentSource
      const map = this.sourcesMap
      map.set(getSourceUniqueKey(source), JSON.parse(JSON.stringify(source)))
      this.saveSources(Array.from(map.values()))
    },
    changeCurrentSource(source: unknown, preserveHistory = false) {
      try {
        const next = normalizeSourceForEdit(source, isBookSource) as Source
        if (preserveHistory) {
          this.recordCurrentEdit()
          recordEdit(this.editHistoryState, next, Date.now(), true)
        } else {
          // 不保留历史时为选中的源新建编辑历史，避免跨源撤销。
          this.editHistoryState = createEditHistory(next)
        }
        this.currentSource = next
        this.sourceEditError = ''
        return true
      } catch (error) {
        this.sourceEditError = error instanceof Error ? error.message : '源格式无效'
        return false
      }
    },
    changeTabName(tabName: string) {
      this.currentTab = tabName
      localStorage.setItem('tabName', tabName)
    },
    changeEditTabSource(source: unknown) {
      this.editTabValid = false
      try {
        this.editTabSource = normalizeSourceForEdit(source, isBookSource) as Source
        this.editTabValid = true
        this.sourceEditError = ''
        return true
      } catch (error) {
        this.sourceEditError = error instanceof Error ? error.message : '源格式无效'
        return false
      }
    },
    recordCurrentEdit() {
      recordEdit(this.editHistoryState, this.currentSource)
    },
    editHistoryUndo() {
      this.recordCurrentEdit()
      const previous = undoEdit(this.editHistoryState)
      if (previous) this.currentSource = previous as Source
    },
    editHistoryRedo() {
      this.recordCurrentEdit()
      const next = redoEdit(this.editHistoryState)
      if (next) this.currentSource = next as Source
    },
    clearAllHistory() {
      this.editHistoryState = createEditHistory(this.currentSource)
    },
    clearEdit() {
      this.recordCurrentEdit()
      const empty = JSON.parse(JSON.stringify(emptySource)) as Source
      recordEdit(this.editHistoryState, empty, Date.now(), true)
      this.currentSource = empty
      this.editTabSource = {} as Source
      this.editTabValid = false
      this.sourceEditError = ''
    },

    // 清空本地书源、订阅源及批量保存结果列表。
    clearAllSource() {
      this.bookSources = []
      this.rssSources = []
      this.savedSources = []
    },
  },
})
