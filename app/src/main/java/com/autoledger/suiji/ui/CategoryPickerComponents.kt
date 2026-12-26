package com.autoledger.suiji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.suiji.data.db.CategoryEntity
import com.autoledger.suiji.data.db.TransactionEntity
import com.autoledger.suiji.data.model.TransactionType
import com.autoledger.suiji.domain.TagAndReimburseHelper

fun CategoryEntity.fullDisplayName(catMap: Map<Long, CategoryEntity>): String {
    val parent = parentId?.let { catMap[it] }
    return if (parent != null) "${parent.name} · $name" else name
}

fun CategoryEntity.rootCategory(catMap: Map<Long, CategoryEntity>): CategoryEntity {
    return parentId?.let { catMap[it] } ?: this
}

fun collectExistingTags(transactions: List<TransactionEntity>): List<Pair<String, Int>> {
    val counts = LinkedHashMap<String, Int>()
    for (tx in transactions) {
        for (tag in tx.tagList) {
            counts[tag] = (counts[tag] ?: 0) + 1
        }
    }
    val defaults = listOf("#公司报销", "#出差", "#旅行", "#家庭", "#会员")
    for (d in defaults) {
        if (d !in counts) counts[d] = 0
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key to it.value }
}

@Composable
fun CategoryIconBadge(
    category: CategoryEntity?,
    parent: CategoryEntity? = null,
    txType: String = TransactionType.EXPENSE.name,
    sizeDp: Int = 38
) {
    val baseColor = when (txType) {
        TransactionType.REFUND.name -> SuijiGreen
        TransactionType.REPAYMENT.name -> SuijiBlue
        TransactionType.TRANSFER.name -> SuijiMuted
        else -> runCatching {
            Color(android.graphics.Color.parseColor(category?.colorHex ?: parent?.colorHex ?: "#1E6BF1"))
        }.getOrDefault(SuijiBlue)
    }
    val icon = CategoryIconCatalog.iconForTransactionType(txType, category, parent)

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(baseColor.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = category?.name,
            tint = baseColor,
            modifier = Modifier.size((sizeDp * 0.54f).dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TwoLevelCategoryPicker(
    categories: List<CategoryEntity>,
    targetType: TransactionType,
    selectedCategoryId: Long?,
    onSelectCategory: (CategoryEntity) -> Unit,
    onCreateCategory: ((CategoryEntity) -> Unit)? = null
) {
    val typeStr = if (targetType == TransactionType.INCOME) TransactionType.INCOME.name else TransactionType.EXPENSE.name
    val active = remember(categories, typeStr) {
        categories.filter { !it.isArchived && it.type == typeStr }
    }
    val majors = remember(active) {
        active.filter { it.parentId == null }.sortedBy { it.sortOrder }
    }
    val childrenByParent = remember(active) {
        active.filter { it.parentId != null }.groupBy { it.parentId!! }
    }
    val catMap = remember(active) { active.associateBy { it.id } }

    val selectedCat = selectedCategoryId?.let { catMap[it] }
    var activeMajorId by remember(majors, selectedCategoryId) {
        mutableStateOf(selectedCat?.parentId ?: selectedCat?.id ?: majors.firstOrNull()?.id)
    }

    // 随手新增一级或二级目录的弹窗状态：null=关闭, Pair(isSub, parentId)
    var createDialogTarget by remember { mutableStateOf<Pair<Boolean, Long?>?>(null) }

    LaunchedEffect(selectedCategoryId) {
        val cat = selectedCategoryId?.let { catMap[it] }
        if (cat != null) {
            activeMajorId = cat.parentId ?: cat.id
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("一级目录", fontSize = 12.sp, color = SuijiMuted, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            majors.forEach { major ->
                val tintColor = runCatching { Color(android.graphics.Color.parseColor(major.colorHex)) }.getOrDefault(SuijiBlue)
                val isSelectedMajor = activeMajorId == major.id
                FilterChip(
                    selected = isSelectedMajor,
                    onClick = {
                        activeMajorId = major.id
                        val subs = childrenByParent[major.id].orEmpty()
                        if (subs.isEmpty()) {
                            onSelectCategory(major)
                        } else if (selectedCat?.parentId != major.id) {
                            onSelectCategory(subs.first())
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = CategoryIconCatalog.iconForCategory(major),
                            contentDescription = null,
                            tint = tintColor,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(major.name, fontSize = 12.sp) }
                )
            }
            if (onCreateCategory != null) {
                AssistChip(
                    onClick = { createDialogTarget = false to null },
                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp)) },
                    label = { Text("新增一级", fontSize = 12.sp) }
                )
            }
        }

        val currentMajor = activeMajorId?.let { catMap[it] }
        val currentSubs = activeMajorId?.let { childrenByParent[it].orEmpty() }.orEmpty()
        if (currentSubs.isNotEmpty() || (onCreateCategory != null && currentMajor != null)) {
            Text(
                text = if (currentMajor != null) "二级目录（${currentMajor.name}）" else "二级目录",
                fontSize = 12.sp,
                color = SuijiMuted,
                fontWeight = FontWeight.Medium
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                currentSubs.forEach { sub ->
                    val tintColor = runCatching { Color(android.graphics.Color.parseColor(sub.colorHex)) }.getOrDefault(SuijiBlue)
                    val label = if (sub.defaultReimbursePercent > 0) {
                        "${sub.name}(${sub.defaultReimbursePercent}%报)"
                    } else {
                        sub.name
                    }
                    FilterChip(
                        selected = selectedCategoryId == sub.id,
                        onClick = { onSelectCategory(sub) },
                        leadingIcon = {
                            Icon(
                                imageVector = CategoryIconCatalog.iconForCategory(sub, currentMajor),
                                contentDescription = null,
                                tint = tintColor,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
                if (onCreateCategory != null && currentMajor != null) {
                    AssistChip(
                        onClick = { createDialogTarget = true to currentMajor.id },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        label = { Text("新增二级", fontSize = 12.sp) }
                    )
                }
            }
        }
    }

    createDialogTarget?.let { (isSub, parentId) ->
        val parentCat = parentId?.let { catMap[it] }
        QuickCreateCategoryDialog(
            title = if (isSub && parentCat != null) "在「${parentCat.name}」下新增二级目录" else "新增一级目录",
            parentCat = parentCat,
            targetType = targetType,
            onDismiss = { createDialogTarget = null },
            onConfirm = { newCat ->
                onCreateCategory?.invoke(newCat)
                createDialogTarget = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickCreateCategoryDialog(
    title: String,
    parentCat: CategoryEntity?,
    targetType: TransactionType,
    onDismiss: () -> Unit,
    onConfirm: (CategoryEntity) -> Unit
) {
    val colors = listOf("#1E6BF1", "#FF7043", "#43A047", "#00897B", "#5C6BC0", "#EC407A", "#E53935", "#AB47BC", "#FB8C00", "#8D6E63")
    var name by remember { mutableStateOf("") }
    var aiDesc by remember { mutableStateOf("") }
    var selectedIconKey by remember { mutableStateOf(parentCat?.iconKey?.takeIf { it != "category" } ?: "bag") }
    var selectedColor by remember { mutableStateOf(parentCat?.colorHex ?: "#1E6BF1") }
    var defaultReimb by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("分类名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("选择图标", fontSize = 12.sp, color = SuijiMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryIconCatalog.selectableIcons.take(24).forEach { opt ->
                        val isPicked = selectedIconKey == opt.key
                        Surface(
                            color = if (isPicked) SuijiBlue.copy(alpha = 0.22f) else SuijiColors.chipBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.clickable { selectedIconKey = opt.key }
                        ) {
                            Icon(
                                imageVector = opt.icon,
                                contentDescription = opt.label,
                                tint = if (isPicked) SuijiColors.accentBlue else SuijiColors.textSecondary,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(20.dp)
                            )
                        }
                    }
                }
                if (parentCat == null) {
                    Text("选择主题色", fontSize = 12.sp, color = SuijiMuted)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        colors.forEach { hex ->
                            val c = Color(android.graphics.Color.parseColor(hex))
                            Box(
                                modifier = Modifier
                                    .size(if (selectedColor == hex) 28.dp else 22.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .clickable { selectedColor = hex }
                            )
                        }
                    }
                }
                if (targetType == TransactionType.EXPENSE) {
                    Text("默认公司报销比例（一般选无）", fontSize = 12.sp, color = SuijiMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = defaultReimb == 0, onClick = { defaultReimb = 0 }, label = { Text("无", fontSize = 11.sp) })
                        FilterChip(selected = defaultReimb == 50, onClick = { defaultReimb = 50 }, label = { Text("50%", fontSize = 11.sp) })
                        FilterChip(selected = defaultReimb == 100, onClick = { defaultReimb = 100 }, label = { Text("100%", fontSize = 11.sp) })
                    }
                }
                OutlinedTextField(
                    value = aiDesc,
                    onValueChange = { aiDesc = it },
                    label = { Text("给 AI 看的说明（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(
                        CategoryEntity(
                            name = name.trim(),
                            type = targetType.name,
                            iconKey = selectedIconKey,
                            colorHex = selectedColor,
                            aiDescription = aiDesc.trim(),
                            sortOrder = 55,
                            parentId = parentCat?.id,
                            defaultReimbursePercent = defaultReimb
                        )
                    )
                }
            ) { Text("确定新增") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 存量标签直接点选 + 新标签才手动输入组件。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagSelectorBlock(
    selectedTagsCsv: String,
    existingTags: List<Pair<String, Int>>,
    onTagsChanged: (String) -> Unit
) {
    var showNewTagInput by remember { mutableStateOf(false) }
    var newTagDraft by remember { mutableStateOf("") }

    val selectedList = remember(selectedTagsCsv) {
        selectedTagsCsv.split(",", " ", "，")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { if (it.startsWith("#")) it else "#$it" }
            .distinct()
    }

    // 合并所有存量标签 + 当前已选但尚未入库的标签
    val allChoices = remember(existingTags, selectedList) {
        val base = existingTags.map { it.first }.toMutableList()
        for (s in selectedList) {
            if (base.none { it.equals(s, ignoreCase = true) }) {
                base.add(0, s)
            }
        }
        base
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            allChoices.forEach { tag ->
                val isSelected = selectedList.any { it.equals(tag, ignoreCase = true) }
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        val next = if (isSelected) {
                            selectedList.filterNot { it.equals(tag, ignoreCase = true) }.joinToString(",")
                        } else {
                            TagAndReimburseHelper.mergeTags(selectedTagsCsv, listOf(tag))
                        }
                        onTagsChanged(next)
                    },
                    label = { Text(tag, fontSize = 12.sp) }
                )
            }
            AssistChip(
                onClick = { showNewTagInput = !showNewTagInput },
                leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp)) },
                label = { Text("新建标签", fontSize = 12.sp) }
            )
        }

        if (showNewTagInput) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newTagDraft,
                    onValueChange = { newTagDraft = it },
                    placeholder = { Text("输入新标签名（如：旅游、双十一）") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    enabled = newTagDraft.isNotBlank(),
                    onClick = {
                        val next = TagAndReimburseHelper.mergeTags(selectedTagsCsv, listOf(newTagDraft.trim()))
                        onTagsChanged(next)
                        newTagDraft = ""
                        showNewTagInput = false
                    }
                ) { Text("添加") }
            }
        }
    }
}
