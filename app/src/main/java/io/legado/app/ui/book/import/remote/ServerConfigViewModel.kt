package io.legado.app.ui.book.import.remote

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.data.repository.ServerConfigRepository
import io.legado.app.domain.gateway.ServerConfigGateway
import io.legado.app.domain.model.ServerConfigSnapshot
import io.legado.app.utils.toastOnUi

/** 编辑服务器配置，事务成功后才替换页面内存快照。 */
class ServerConfigViewModel(
    application: Application,
    private val gateway: ServerConfigGateway
) : BaseViewModel(application) {
    constructor(application: Application) : this(application, ServerConfigRepository.createDefault())

    var server: ServerConfigSnapshot? = null
    private var saving = false

    fun init(id: Long?, onSuccess: () -> Unit) {
        // 旋转屏幕重新创建界面时保留副本，并为新视图重新绑定配置输入框。
        if (server != null) {
            onSuccess.invoke()
            return
        }
        executeLazy {
            if (id != null) gateway.load(id) else ServerConfigSnapshot()
        }.onSuccess {
            server = it
            onSuccess.invoke()
        }.start()
    }

    fun save(server: ServerConfigSnapshot, onSuccess: () -> Unit) {
        if (saving) return
        saving = true
        val previousId = this.server?.id
        val replacement = server.copy()
        executeLazy {
            gateway.save(previousId, replacement)
        }.onSuccess {
            this@ServerConfigViewModel.server = it
            onSuccess.invoke()
        }.onError {
            context.toastOnUi("保存出错\n${it.localizedMessage}")
        }.onFinally {
            saving = false
        }.start()
    }
}
