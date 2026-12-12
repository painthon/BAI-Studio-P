package com.bai.studio.ui

import com.bai.studio.ai.ChallengeExtractor
import com.bai.studio.data.repository.ChallengeRepository
import com.bai.studio.domain.model.ChallengeBrief
import com.bai.studio.ui.viewmodel.ChallengeIntelViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class ChallengeIntelViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var extractor: ChallengeExtractor
    private lateinit var repository: ChallengeRepository
    private val challengesFlow = MutableStateFlow<List<ChallengeBrief>>(emptyList())

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        extractor = mock()
        repository = mock()
        whenever(repository.challenges).thenReturn(challengesFlow)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `fetchAndSaveFromUrl and extractAndSaveFromText persist extracted briefs`() = runTest(testDispatcher) {
        val urlBrief = ChallengeBrief(
            id = "c1",
            title = "Web CTF",
            sourceUrl = "https://example.com/ctf",
            rawSourceText = "raw",
            rules = listOf("Rule A")
        )
        val textBrief = ChallengeBrief(
            id = "c2",
            title = "Pasted CTF",
            rawSourceText = "pasted",
            rules = listOf("Rule B")
        )
        whenever(extractor.fetchAndExtractFromUrl("https://example.com/ctf")).thenReturn(Result.success(urlBrief))
        whenever(extractor.extractFromText("pasted", "Pasted CTF")).thenReturn(Result.success(textBrief))
        whenever(repository.save(any())).thenAnswer { invocation ->
            val item = invocation.getArgument<ChallengeBrief>(0)
            challengesFlow.value = listOf(item) + challengesFlow.value.filterNot { it.id == item.id }
            item
        }
        whenever(repository.delete("c1")).thenReturn(true)

        val vm = ChallengeIntelViewModel(extractor, repository)
        advanceUntilIdle()

        vm.fetchAndSaveFromUrl("https://example.com/ctf")
        advanceUntilIdle()
        assertEquals("c1", vm.uiState.value.selectedChallenge?.id)
        verify(repository).save(urlBrief)

        vm.extractAndSaveFromText("pasted", "Pasted CTF")
        advanceUntilIdle()
        assertEquals("c2", vm.uiState.value.selectedChallenge?.id)
        assertNotNull(vm.uiState.value.statusMessage)

        vm.deleteChallenge("c1")
        advanceUntilIdle()
        verify(repository).delete("c1")

        vm.clearSelection()
        assertNull(vm.uiState.value.selectedChallenge)
    }
}
