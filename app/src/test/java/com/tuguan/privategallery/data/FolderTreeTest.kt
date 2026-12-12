package com.tuguan.privategallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 多层文件夹的树操作契约。
 *
 * 这几条直接对应「删除文件夹」和「面包屑路径」两个用户可见行为：
 * 少删一层会留下孤儿文件夹，多删一层会误伤同名的兄弟节点，成环则直接卡死界面。
 */
class FolderTreeTest {

    private fun folder(id: String, parent: String? = null, name: String = id) =
        MediaFolder(id = id, name = name, kind = MediaKind.IMAGE, createdAt = 0L, parentId = parent)

    // 2024 / 旅行 / 海边，另有同层的 2025
    private val folders = listOf(
        folder("2024"),
        folder("2025"),
        folder("travel", parent = "2024", name = "旅行"),
        folder("beach", parent = "travel", name = "海边"),
        folder("city", parent = "travel", name = "城市")
    )

    @Test
    fun subtreeContainsDescendantsOnly() {
        assertEquals(setOf("travel", "beach", "city"), FolderTree.subtreeIds(folders, "travel"))
        assertEquals(setOf("2024", "travel", "beach", "city"), FolderTree.subtreeIds(folders, "2024"))
        // 兄弟节点不能被牵连
        assertEquals(setOf("2025"), FolderTree.subtreeIds(folders, "2025"))
        assertEquals(setOf("beach"), FolderTree.subtreeIds(folders, "beach"))
    }

    @Test
    fun pathIsOrderedFromTopToLeaf() {
        val path = FolderTree.pathTo(folders, "beach").map { it.name }
        assertEquals(listOf("2024", "旅行", "海边"), path)
        assertEquals(emptyList<MediaFolder>(), FolderTree.pathTo(folders, "missing"))
    }

    @Test
    fun depthStartsAtZeroForTopLevel() {
        assertEquals(-1, FolderTree.depthOf(folders, null))
        assertEquals(0, FolderTree.depthOf(folders, "2024"))
        assertEquals(1, FolderTree.depthOf(folders, "travel"))
        assertEquals(2, FolderTree.depthOf(folders, "beach"))
    }

    @Test
    fun cyclicParentsDoNotHang() {
        // 元数据被外部改坏、a <-> b 互为父节点时也不能死循环
        val cyclic = listOf(
            folder("a", parent = "b"),
            folder("b", parent = "a")
        )
        val subtree = FolderTree.subtreeIds(cyclic, "a")
        assertTrue(subtree.contains("a"))
        assertTrue(subtree.size <= 2)
        assertTrue(FolderTree.pathTo(cyclic, "a").size <= 2)
    }
}
