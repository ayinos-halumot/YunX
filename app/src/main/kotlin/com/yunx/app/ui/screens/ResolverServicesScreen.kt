/*
 * YunX (云析) - A network drive share-link parser and high-speed downloader for Android.
 * Copyright (C) 2026 CYQawa
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.yunx.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yunx.app.R
import com.yunx.app.data.network.resolver.ResolverEndpoint
import com.yunx.app.data.network.resolver.ResolverRegistry
import com.yunx.app.data.prefs.SettingsRepository
import com.yunx.app.ui.theme.ListGroupPos
import com.yunx.app.ui.theme.listGroupShape

/**
 * 「解析服务」二级页：给看不懂技术细节的用户一个能点、能开关、能填地址的地方。
 *
 * 交互（刻意简单）：
 * - 一行一个服务：左边名称+地址，右边开关；**点整行进入编辑**（不是长按，新手也能发现）
 * - 底部「添加服务」/「恢复默认」
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResolverServicesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { SettingsRepository(context) }
    var list by remember { mutableStateOf(ResolverRegistry.endpoints()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }

    fun persist(next: List<ResolverEndpoint>) {
        list = next
        repo.resolverEndpointsJson = ResolverRegistry.setAll(next)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_resolver_section)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.sh_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_resolver_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            list.forEachIndexed { index, ep ->
                SettingsItem(
                    icon = Icons.Outlined.Extension,
                    title = ep.name,
                    description = ep.template,
                    shape = listGroupShape(
                        when {
                            list.size == 1 -> ListGroupPos.SINGLE
                            index == 0 -> ListGroupPos.FIRST
                            index == list.lastIndex -> ListGroupPos.LAST
                            else -> ListGroupPos.MIDDLE
                        }
                    ),
                    onClick = { editingIndex = index },
                    trailing = {
                        Switch(
                            checked = ep.enabled,
                            onCheckedChange = { checked ->
                                persist(list.toMutableList().also { it[index] = ep.copy(enabled = checked) })
                            }
                        )
                    }
                )
            }

            Spacer(Modifier.height(12.dp))
            SettingsItem(
                icon = Icons.Outlined.Add,
                title = stringResource(R.string.settings_resolver_add),
                description = stringResource(R.string.settings_resolver_add_desc),
                onClick = { adding = true }
            )
            SettingsItem(
                icon = Icons.Outlined.Restore,
                title = stringResource(R.string.settings_resolver_reset),
                description = stringResource(R.string.settings_resolver_reset_desc),
                onClick = { persist(ResolverRegistry.DEFAULT) }
            )
        }
    }

    val editTarget = editingIndex?.let { list.getOrNull(it) }
    if (editTarget != null || adding) {
        ResolverEditDialog(
            initial = editTarget,
            onDismiss = { editingIndex = null; adding = false },
            onDelete = {
                editingIndex?.let { i -> persist(list.toMutableList().also { it.removeAt(i) }) }
                editingIndex = null; adding = false
            },
            onSave = { ep ->
                val next = list.toMutableList()
                val i = editingIndex
                if (i != null && i in next.indices) next[i] = ep else next.add(ep)
                persist(next)
                editingIndex = null; adding = false
            }
        )
    }
}

/** 编辑弹窗：名称 / 地址模板 / API Key（可选）；已有条目可删除 */
@Composable
private fun ResolverEditDialog(
    initial: ResolverEndpoint?,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (ResolverEndpoint) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var template by remember { mutableStateOf(initial?.template.orEmpty()) }
    var key by remember { mutableStateOf(initial?.apiKey.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (initial == null) R.string.settings_resolver_add else R.string.settings_resolver_edit))
        },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.settings_resolver_name)) },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it },
                    label = { Text(stringResource(R.string.settings_resolver_template)) },
                    supportingText = { Text("{url} 或 {id}") },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(R.string.settings_resolver_key)) },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = template.contains("{url}") || template.contains("{id}"),
                onClick = {
                    onSave(
                        ResolverEndpoint(
                            name = name.ifBlank { template.trim() },
                            template = template.trim(),
                            apiKey = key.trim(),
                            enabled = initial?.enabled ?: true
                        )
                    )
                }
            ) { Text(stringResource(R.string.settings_resolver_save)) }
        },
        dismissButton = {
            Row(modifier = Modifier.fillMaxWidth()) {
                if (initial != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.settings_resolver_delete)) }
                    Spacer(Modifier.weight(1f))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.sh_cancel)) }
            }
        }
    )
}
