package io.legado.app.model.debug

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugLogSnapshotTest {

    private class PayloadException(val retained: Any) : RuntimeException(
        "script failed", IllegalStateException("original cause")
    )

    @Test
    fun `异常快照不保留原异常和嵌套对象`() {
        val original = PayloadException(Any()).apply {
            addSuppressed(IllegalArgumentException("suppressed detail"))
            stackTrace = arrayOf(StackTraceElement("Rule", "evaluate", "Rule.js", 8))
        }

        val snapshot = original.detachedForDebugLog()

        assertNotSame(original, snapshot)
        assertEquals(DetachedDebugThrowable::class.java, snapshot.javaClass)
        assertEquals(original.toString(), snapshot.toString())
        assertEquals(original.message, snapshot.message)
        assertArrayEquals(original.stackTrace, snapshot.stackTrace)
        assertEquals(original.stackTraceToString(), snapshot.traceText)
        assertNull(snapshot.cause)
        assertTrue(snapshot.suppressed.isEmpty())
        assertSame(snapshot, snapshot.detachedForDebugLog())
    }

    @Test
    fun `JS记录转换后仅异常引用改变且不修改原记录`() {
        val original = PayloadException(Any())
        val record = JsExecutionRecord(
            jsCode = "throw Error('test')",
            context = JsExecutionContext(baseUrl = "https://example.invalid"),
            result = "partial result",
            duration = 12,
            error = original,
            startTime = 100
        )

        val snapshot = record.detachedForDebugLog()

        assertNotSame(record, snapshot)
        assertTrue(snapshot.error is DetachedDebugThrowable)
        assertNotSame(original, snapshot.error)
        assertSame(original, record.error)
        assertEquals(record.copy(error = snapshot.error), snapshot)
        assertSame(record.context, snapshot.context)
    }

    @Test
    fun `规则树根和多层子节点的异常均转为独立快照`() {
        val original = PayloadException(Any())
        val leaf = RuleExecutionNode(
            stepIndex = 2, ruleType = RuleType.JS, ruleContent = "leaf", error = original
        )
        val child = RuleExecutionNode(
            stepIndex = 1, ruleType = RuleType.REGEX, ruleContent = "child", children = listOf(leaf)
        )
        val root = RuleExecutionNode(
            stepIndex = 0, ruleType = RuleType.ROOT, ruleContent = "root",
            error = original, children = listOf(child)
        )
        val tree = RuleExecutionTree(
            sourceUrl = "https://example.invalid", sourceName = "test", operation = "详情",
            fullRule = "test-rule", root = root, startTime = 100, totalDuration = 25
        )

        val snapshot = tree.detachedForDebugLog()
        val nodes = snapshot.flatten()

        assertNotSame(tree, snapshot)
        assertNotSame(root, snapshot.root)
        assertNotSame(root.children, snapshot.root.children)
        assertEquals(tree.copy(root = snapshot.root), snapshot)
        assertEquals(3, nodes.size)
        assertTrue(nodes[0].error is DetachedDebugThrowable)
        assertNull(nodes[1].error)
        assertTrue(nodes[2].error is DetachedDebugThrowable)
        assertNotSame(original, nodes[0].error)
        assertNotSame(original, nodes[2].error)
        assertSame(original, root.error)
        assertSame(original, leaf.error)
        assertEquals(root.copy(error = nodes[0].error, children = listOf(nodes[1])), nodes[0])
        assertEquals(child.copy(children = listOf(nodes[2])), nodes[1])
        assertEquals(leaf.copy(error = nodes[2].error), nodes[2])
    }

    @Test
    fun `成功记录和无异常规则树保持成功与全部字段`() {
        val record = JsExecutionRecord("1 + 1", JsExecutionContext(), result = "2")
        val tree = RuleExecutionTree(
            sourceUrl = null, sourceName = null, operation = null, fullRule = "ok",
            root = RuleExecutionNode(stepIndex = 0, ruleType = RuleType.ROOT, ruleContent = "ok")
        )

        assertEquals(record, record.detachedForDebugLog())
        assertTrue(record.detachedForDebugLog().isSuccess())
        assertEquals(tree, tree.detachedForDebugLog())
        assertTrue(tree.detachedForDebugLog().isSuccess())
    }
}
