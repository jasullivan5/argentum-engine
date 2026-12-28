package com.wingedsheep.engine.scenarios

import com.wingedsheep.engine.state.components.battlefield.CountersComponent
import com.wingedsheep.engine.state.components.identity.CardComponent
import com.wingedsheep.engine.support.GameTestDriver
import com.wingedsheep.engine.support.TestCards
import com.wingedsheep.mtg.sets.definitions.vow.cards.ToxrillTheCorrosive
import com.wingedsheep.sdk.core.CounterType
import com.wingedsheep.sdk.core.Format
import com.wingedsheep.sdk.core.Step
import com.wingedsheep.sdk.model.Deck
import com.wingedsheep.sdk.model.EntityId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ToxrillTheCorrosiveScenarioTest : FunSpec({
    test("a teammate's creature gets slime, shrinks, and creates a Slug when it dies") {
        val driver = GameTestDriver()
        driver.registerCards(TestCards.all + listOf(ToxrillTheCorrosive))
        val (controller, teammate, opponent) = driver.initMultiplayer(
            decks = List(4) { Deck.of("Forest" to 40) },
            format = Format.TwoHeadedGiant(),
            teams = listOf(listOf(0, 1), listOf(2, 3)),
        )
        driver.state.areOpponents(controller, teammate) shouldBe false
        driver.passPriorityUntil(Step.PRECOMBAT_MAIN)
        val toxrill = driver.putCreatureOnBattlefield(controller, ToxrillTheCorrosive.name)
        val allyCreature = driver.putCreatureOnBattlefield(teammate, "Llanowar Elves")
        val opposingCreature = driver.putCreatureOnBattlefield(opponent, "Llanowar Elves")
        driver.replaceState(driver.state.updateEntity(opposingCreature) { entity ->
            entity.with(CountersComponent(mapOf(CounterType.PLUS_ONE_PLUS_ONE to 1)))
        })
        driver.passPriorityUntil(Step.END)
        driver.state.stack.size shouldBe 1
        repeat(4) { driver.passPriority(checkNotNull(driver.state.priorityPlayerId)).error shouldBe null }
        driver.state.getBattlefield(teammate).contains(allyCreature) shouldBe false
        driver.state.getBattlefield(opponent).contains(opposingCreature) shouldBe true
        fun slime(id: EntityId): Int =
            driver.state.getEntity(id)?.get<CountersComponent>()?.getCount(CounterType.SLIME) ?: 0
        slime(opposingCreature) shouldBe 1
        slime(toxrill) shouldBe 0
        driver.state.projectedState.getToughness(opposingCreature) shouldBe 1
        driver.state.stack.size shouldBe 1

        repeat(4) { driver.passPriority(checkNotNull(driver.state.priorityPlayerId)).error shouldBe null }
        driver.state.getBattlefield(controller).count { id ->
            driver.state.getEntity(id)?.get<CardComponent>()?.name == "Slug Token"
        } shouldBe 1
    }
})
