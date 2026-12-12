package com.tuguan.privategallery.data

/**
 * 文件夹树的纯函数工具。
 *
 * 文件夹现在是多层结构（`2024 / 旅行 / 海边`），删除一个节点必须连带它的整棵子树。
 * 这段逻辑不碰 Android API，所以能直接用本地单测覆盖——树形结构最容易写错的就是这里：
 * 漏掉孙辈、或者父子关系成环时死循环。
 */
object FolderTree {

    /** [rootId] 及其所有后代的 id（含自身）。环形父子关系也不会死循环。 */
    fun subtreeIds(folders: List<MediaFolder>, rootId: String): Set<String> {
        val children = HashMap<String?, MutableList<String>>()
        folders.forEach { folder ->
            children.getOrPut(folder.parentId) { mutableListOf() }.add(folder.id)
        }
        val result = LinkedHashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(rootId)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            // visited 兜底：数据被外部改坏、出现环时最多遍历一圈就停
            if (!result.add(current)) continue
            children[current]?.forEach { stack.addLast(it) }
        }
        return result
    }

    /** 从顶层到 [id] 的路径（含自身）。找不到时返回空列表；成环时在环上停住。 */
    fun pathTo(folders: List<MediaFolder>, id: String): List<MediaFolder> {
        val byId = folders.associateBy { it.id }
        val chain = ArrayList<MediaFolder>()
        val seen = HashSet<String>()
        var cursor: MediaFolder? = byId[id] ?: return emptyList()
        while (cursor != null && seen.add(cursor.id)) {
            chain.add(cursor)
            cursor = cursor.parentId?.let { byId[it] }
        }
        return chain.asReversed()
    }

    /** 层级深度：顶层文件夹为 0。 */
    fun depthOf(folders: List<MediaFolder>, id: String?): Int {
        if (id == null) return -1
        val path = pathTo(folders, id)
        return if (path.isEmpty()) 0 else path.size - 1
    }
}
