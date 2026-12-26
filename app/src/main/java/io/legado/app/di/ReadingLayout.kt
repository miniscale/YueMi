package io.legado.app.di

import io.legado.app.model.ReadingLayoutPort
import io.legado.app.ui.book.read.page.provider.DefaultReadingLayoutPort

/** 阅读单例构造时只取轻量适配器，不能回调阅读单例或提前初始化排版画笔。 */
internal fun provideReadingLayout(): ReadingLayoutPort = DefaultReadingLayoutPort
