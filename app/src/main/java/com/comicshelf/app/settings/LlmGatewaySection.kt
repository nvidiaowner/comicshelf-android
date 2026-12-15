package com.comicshelf.app.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.reader.LlmEndpoints
import com.comicshelf.app.reader.LlmGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LlmGatewaySection() {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(CsSettings.get("llm_url", "")) }
    var key by remember { mutableStateOf(CsSettings.get("llm_key", "")) }
    var model by remember { mutableStateOf(CsSettings.get("llm_model", "")) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf<List<String>?>(null) }

    Text("设备识别文字，只将识别出的文字发给网关生成译文。",
         style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        address, { address = it; message = null },
        label = { Text("网关地址") }, placeholder = { Text("http://电脑的局域网IP:4000/v1") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        key, { key = it; message = null },
        label = { Text("API Key（网关要求时填写）") }, visualTransformation = PasswordVisualTransformation(),
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        model, { model = it; message = null },
        label = { Text("翻译模型") }, placeholder = { Text("获取模型列表，或手动填写模型名") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    Row {
        OutlinedButton(enabled = !busy && address.isNotBlank(), onClick = {
            message = null
            busy = true
            val url = address
            val token = key
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { LlmGateway.models(url, token) } }
                result.onSuccess {
                    if (it.isEmpty()) message = "此 API Key 没有可用模型"
                    else models = it
                }.onFailure {
                    message = "获取失败：${it.message ?: "无法连接网关"}"
                }
                busy = false
            }
        }) { Text(if (busy) "获取中…" else "获取模型") }
        Spacer(Modifier.width(8.dp))
        Button(enabled = !busy && address.isNotBlank(), onClick = {
            val error = runCatching { LlmEndpoints.parse(address) }.exceptionOrNull()
            if (error != null) {
                message = error.message
            } else {
                CsSettings.set("llm_url", address.trim())
                CsSettings.set("llm_key", key.trim())
                CsSettings.set("llm_model", model.trim())
                CsSettings.save()
                message = "网关配置已保存"
            }
        }) { Text("保存配置") }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    models?.let { choices ->
        var filter by remember(choices) { mutableStateOf("") }
        val visible = remember(choices, filter) { choices.filter { it.contains(filter.trim(), ignoreCase = true) } }
        AlertDialog(
            onDismissRequest = { models = null },
            title = { Text("选择翻译模型") },
            text = {
                Column {
                    OutlinedTextField(filter, { filter = it }, label = { Text("搜索模型") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 288.dp)) {
                        items(visible, key = { it }) { id ->
                            TextButton(onClick = {
                                model = id
                                models = null
                                message = "已选模型，点「保存配置」应用"
                            }, modifier = Modifier.fillMaxWidth()) { Text(id) }
                        }
                        if (visible.isEmpty()) item { Text("没有匹配的模型") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { models = null }) { Text("取消") } },
        )
    }
}
