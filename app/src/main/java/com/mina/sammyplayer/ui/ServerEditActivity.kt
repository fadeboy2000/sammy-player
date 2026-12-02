package com.mina.sammyplayer.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.R
import com.mina.sammyplayer.data.Server
import com.mina.sammyplayer.data.ServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ServerEditActivity : AppCompatActivity() {
    private var editing: Server? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_server_edit)
        val host = findViewById<EditText>(R.id.host)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val share = findViewById<EditText>(R.id.share)
        val name = findViewById<EditText>(R.id.name)
        val domain = findViewById<EditText>(R.id.domain)
        val status = findViewById<TextView>(R.id.status)
        val save = findViewById<TextView>(R.id.btnSave)
        val del = findViewById<TextView>(R.id.btnDelete)
        save.focusPop(1.08f); del.focusPop(1.08f)

        editing = intent.getStringExtra(EXTRA_ID)?.let { app.servers.get(it) }
        editing?.let {
            findViewById<TextView>(R.id.heading).text = "編輯 NAS 連線"
            host.setText(it.host); user.setText(it.user); pass.setText(it.pass)
            share.setText(it.share); name.setText(it.name); domain.setText(it.domain)
            del.visibility = View.VISIBLE
        }
        host.requestFocus()

        save.setOnClickListener {
            val h = host.text.toString().trim()
            if (h.isEmpty()) { status.setTextColor(getColor(R.color.pink)); status.text = "請先輸入 NAS 位址"; host.requestFocus(); return@setOnClickListener }
            val s = Server(
                id = editing?.id ?: ServerStore.newId(), name = name.text.toString().trim(), host = h,
                share = share.text.toString().trim().trim('/', '\\').replace('\\', '/'),
                user = user.text.toString().trim(), pass = pass.text.toString(), domain = domain.text.toString().trim(),
            )
            status.setTextColor(getColor(R.color.yellow)); status.text = "連線中…"
            save.isEnabled = false
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching { app.smb.test(s.copy(id = "test-" + s.id)) }
                }
                save.isEnabled = true
                res.onSuccess { shares ->
                    app.smb.forget(s.id)
                    app.servers.save(s)
                    toast("已儲存！找到 ${shares.size} 個共用資料夾")
                    if (editing == null) {
                        startActivity(Intent(this@ServerEditActivity, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_SERVER, s.id))
                    }
                    finish()
                }.onFailure { e ->
                    status.setTextColor(getColor(R.color.pink))
                    status.text = "連線失敗：${e.message ?: e.javaClass.simpleName}"
                    confirm("連線失敗", "${e.message ?: e.javaClass.simpleName}\n\n要先儲存設定嗎？", "仍然儲存") {
                        app.servers.save(s); app.smb.forget(s.id); finish()
                    }
                }
            }
        }
        del.setOnClickListener {
            val e = editing ?: return@setOnClickListener
            confirm("刪除 NAS", "確定刪除「${e.displayName}」？") { app.servers.delete(e.id); app.smb.forget(e.id); finish() }
        }
    }

    companion object { const val EXTRA_ID = "id" }
}
