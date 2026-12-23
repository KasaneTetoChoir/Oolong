package oolong.client.model

import oolong.client.data.block.BlockPlace
import oolong.client.data.block.Blockable
import oolong.client.data.block.blockRulesOf
import oolong.client.model.BlockRule.Condition
import oolong.client.model.BlockRule.Pattern
import oolong.client.ui.settings.block.cleaned
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FlatConditionTest {
    private fun forumName(vararg words: String) = Condition.ForumName(Pattern.Words(words.toList()))
    private fun text(vararg words: String) = Condition.Text(Pattern.Words(words.toList()))

    @Test
    fun `a row with alternatives reads back as one row`() {
        val rows = FlatCondition(
            all = true,
            tests = listOf(
                FlatCondition.Test(forumName("起点"), alternatives = listOf(forumName("yy小说"))),
                FlatCondition.Test(text("雷"), alternatives = listOf(text("绿"), text("男频"))),
            ),
        )
        assertEquals(rows, rows.toCondition().flat())
    }

    @Test
    fun `a row with alternatives alone stays one row`() {
        val rows = FlatCondition(true, listOf(FlatCondition.Test(text("剧透"), negated = true, alternatives = listOf(text("结局")))))
        assertEquals(rows, rows.toCondition().flat())
    }

    @Test
    fun `tests of different kinds joined by or are not alternatives`() {
        val condition = Condition.AllOf(listOf(Condition.AnyOf(listOf(text("剧透"), forumName("原神")))))
        assertNull(condition.flat())
    }

    @Test
    fun `any alternative matches, while the words of one must all be there`() {
        val rows = FlatCondition(
            all = true,
            tests = listOf(
                FlatCondition.Test(forumName("起点"), alternatives = listOf(forumName("yy小说"))),
                FlatCondition.Test(text("剧透 第三章"), alternatives = listOf(text("男频"))),
            ),
        )
        val rules = blockRulesOf(listOf(BlockRule(condition = rows.toCondition())))
        fun check(forum: String, content: String) = rules.check(Blockable(User(1, "a", "", ""), content, BlockPlace.Forum, forum = forum))
        assertNotNull(check("yy小说", "一本男频书"))
        assertNotNull(check("起点", "剧透：第三章"))
        assertNull(check("起点", "剧透一下"))
        assertNull(check("原神", "男频"))
    }

    @Test
    fun `an alternative left empty is let go on saving`() {
        val condition = FlatCondition(true, listOf(FlatCondition.Test(text("雷"), alternatives = listOf(text(""))))).toCondition()
        assertEquals(text("雷"), condition.cleaned().flat()?.tests?.single()?.condition)
        assertEquals(emptyList<Condition>(), condition.cleaned().flat()?.tests?.single()?.alternatives)
    }
}
