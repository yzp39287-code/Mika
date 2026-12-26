package com.wangzan101.mika.core.learn.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files

class GuideCatalogTest {
    @Test fun sameNameInTwoKindsIsAmbiguous() {
        val root = Files.createTempDirectory("skills").toFile()
        File(root, KnowledgeIndex.RESOURCE).apply { parentFile.mkdirs() }.writeText(KnowledgeIndex.encode(listOf(
            IndexEntry(kind = "app", name = "phone", display = "电话", description = "拨号"),
            IndexEntry(kind = "skill", name = "phone", display = "手机", description = "选手机"),
        )))
        for (k in listOf("app", "skill")) File(root, KnowledgeIndex.dirOf(k) + "/phone").apply { mkdirs() }.resolve(KnowledgeIndex.fileOf(k)).writeText("---\nname: phone\n---\n$k")
        val c = GuideCatalog.loadBundled(URLClassLoader(arrayOf(root.toURI().toURL()), null))
        assertEquals("ambiguous_skill", (c.view("phone") as GuideView.Failed).error)
        assertTrue((c.view("skill:phone") as GuideView.Found).content.endsWith("skill"))
    }

    @Test fun longAttachmentTruncated() {
        val big = testCatalog(siteMd("big.com", body = "看 `references/big.md`"), "knowledge/sites/big.com/references/big.md" to "字".repeat(VIEW_LIMIT + 500))
        val v = big.view("site:big.com", "references/big.md") as GuideView.Found
        assertEquals("references/big.md", v.file)
        assertTrue(v.truncated)
        assertEquals(VIEW_LIMIT + 500, v.totalChars)
        assertTrue(v.content.startsWith(UNAVAILABLE_TOOLS_NOTE + "\n" + "字".repeat(VIEW_LIMIT)))
        assertTrue(v.content.endsWith("…(truncated; use file_path to view the other files)"))
        val short = big.view("site:big.com") as GuideView.Found
        assertTrue(!short.truncated && short.totalChars == short.content.length - UNAVAILABLE_TOOLS_NOTE.length - 1)
    }
}
