package com.lin.hippyagent.ui.store

import android.app.Application
import com.lin.hippyagent.core.skill.SkillManager
import com.lin.hippyagent.core.skill.store.SkillSource
import com.lin.hippyagent.core.skill.store.SkillStoreService
import com.lin.hippyagent.core.skill.store.StoreSkillItem
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * M38 回归（卡 89110e89）：prefetchDescriptions 必须批量合并写回，
 * n 个技能只发射 1 次 uiState，而不是逐条 update 的 O(n²)。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SkillStorePrefetchEmissionTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `M38 n=8 预取只发射一次且描述全部落位`() = runBlocking {
        val skills = (0 until 8).map { item(it) }
        val vm = newViewModel(failingId = null)

        seedSkills(vm, skills)
        delay(100) // 等 init 的安装状态/供应商加载落地

        val emissions = mutableListOf<SkillStoreUiState>()
        val job = launch(Dispatchers.Unconfined) { vm.uiState.collect { emissions.add(it) } }
        val baseline = emissions.size

        invokePrefetch(vm, skills)
        awaitDescriptions(vm, expected = 8)
        delay(150)
        job.cancel()

        val prefetchEmissions = emissions.size - baseline
        assertTrue("8 条描述都应写回", vm.uiState.value.skills.all { it.description.isNotBlank() })
        assertEquals("n=8 预取应合并为 1 次 uiState 发射（实测 $prefetchEmissions 次）", 1, prefetchEmissions)
    }

    @Test
    fun `M38 单条失败不影响其余描述`() = runBlocking {
        val skills = (0 until 8).map { item(it) }
        val vm = newViewModel(failingId = "skill-3")

        seedSkills(vm, skills)
        delay(100)

        invokePrefetch(vm, skills)
        awaitDescriptions(vm, expected = 7)
        delay(150)

        val filled = vm.uiState.value.skills.filter { it.description.isNotBlank() }.map { it.identifier }.toSet()
        assertEquals("其余 7 条应全部填充", 7, filled.size)
        assertTrue("失败条目不应被写入描述", "skill-3" !in filled)
    }

    private fun item(id: Int, description: String = "") = StoreSkillItem(
        identifier = "skill-$id",
        name = "skill-$id",
        description = description,
        author = "tester",
        source = SkillSource.LOBEHUB,
        category = "test"
    )

    private fun newViewModel(failingId: String?): SkillStoreViewModel {
        val service = mockk<SkillStoreService>(relaxed = true)
        coEvery { service.getDetail(any(), any()) } coAnswers {
            val id = secondArg<String>()
            if (id == failingId) {
                Result.failure<StoreSkillItem?>(IllegalStateException("boom"))
            } else {
                Result.success(
                    StoreSkillItem(
                        identifier = id,
                        name = id,
                        description = "desc-$id",
                        author = "tester",
                        source = SkillSource.LOBEHUB,
                        category = "test"
                    )
                )
            }
        }
        return SkillStoreViewModel(
            mockk<Application>(relaxed = true),
            service,
            mockk<SkillManager>(relaxed = true)
        )
    }

    private fun seedSkills(vm: SkillStoreViewModel, skills: List<StoreSkillItem>) {
        val field = SkillStoreViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(vm) as MutableStateFlow<SkillStoreUiState>
        flow.value = flow.value.copy(skills = skills, hotSkills = skills)
    }

    private fun invokePrefetch(vm: SkillStoreViewModel, skills: List<StoreSkillItem>) {
        val method = SkillStoreViewModel::class.java
            .getDeclaredMethod("prefetchDescriptions", List::class.java)
            .apply { isAccessible = true }
        method.invoke(vm, skills)
    }

    private suspend fun awaitDescriptions(vm: SkillStoreViewModel, expected: Int, timeoutMs: Long = 3_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline &&
            vm.uiState.value.skills.count { it.description.isNotBlank() } < expected
        ) {
            delay(10)
        }
    }
}
