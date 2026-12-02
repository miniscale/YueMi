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
      bookSources: shallowRef([] as BookSoure[]), // 临时存放所有书源,
      rssSources: shallowRef([] as RssSource[]), // 临时存放所有订阅源
      savedSources: [] as Source[], // 批量保存到阅读app成功的源
      currentSource: JSON.parse(JSON.stringify(emptySource)) as Source, // 当前编辑的源
      currentTab: localStorage.getItem('tabName') || 'editTab',
      editTabSource: {} as Source, // 生成序列化的json数据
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

    //拉取源后保存
    saveSources(data: Source[]) {
      if (isBookSource) {
        this.bookSources = markRaw(data) as BookSoure[]
      } else {
        this.rssSources = markRaw(data) as RssSource[]
      }
    },
    //批量推送
    setPushReturnSources(returnSoures: Source[]) {
      this.savedSources = returnSoures
    },
    //删除源
    deleteSources(data: Source[]) {
      const sources: Source[] = isBookSource
        ? this.bookSources
        : this.rssSources
      data.forEach(source => {
        const index = sources.indexOf(source)
        if (index > -1) sources.splice(index, 1)
      })
    },
    // Save the exact submitted snapshot, even if the user selected another source meanwhile.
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
          // Selecting another source starts a separate editing session.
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

    // clear all source
    clearAllSource() {
      this.bookSources = []
      this.rssSources = []
      this.savedSources = []
    },
  },
})
