package com.wingedsheep.engine.mechanics.targeting

import com.wingedsheep.engine.core.ActionProcessor
import com.wingedsheep.engine.core.ActivateAbility
import com.wingedsheep.engine.core.CastSpell
import com.wingedsheep.engine.core.DamageDealtEvent
import com.wingedsheep.engine.core.GameAction
import com.wingedsheep.engine.core.PassPriority
import com.wingedsheep.engine.core.SpellFizzledEvent
import com.wingedsheep.engine.state.GameState
import com.wingedsheep.engine.state.components.identity.ControllerComponent
import com.wingedsheep.engine.state.components.identity.HexproofFromComponent
import com.wingedsheep.engine.state.components.stack.ChosenTarget
import com.wingedsheep.engine.support.GameTestDriver
import com.wingedsheep.engine.support.TestCards
import com.wingedsheep.mtg.sets.definitions.lea.cards.ProdigalSorcerer
import com.wingedsheep.mtg.sets.definitions.sth.cards.Shock
import com.wingedsheep.mtg.sets.definitions.cmd.cards.ChampionsHelm
import com.wingedsheep.mtg.sets.definitions.m13.cards.KrenkoMobBoss
import com.wingedsheep.mtg.sets.definitions.m13.cards.Switcheroo
import com.wingedsheep.mtg.sets.definitions.mrd.cards.LightningGreaves
import com.wingedsheep.mtg.sets.definitions.`5dn`.cards.VedalkenOrrery
import com.wingedsheep.sdk.core.Color
import com.wingedsheep.sdk.core.Keyword
import com.wingedsheep.sdk.core.Step
import com.wingedsheep.sdk.model.Deck
import com.wingedsheep.sdk.model.EntityId
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ProjectedTargetControllerTest : FunSpec({
    for (protection in TargetProtection.entries) {
        test("${protection.name} across a resolved control change") {
            val game = targetingGame()
            val (driver, owner, other, target) = game
            val equipment = when (protection) {
                TargetProtection.HEXPROOF -> ChampionsHelm
                TargetProtection.SHROUD -> LightningGreaves
                TargetProtection.QUALIFIED -> null
            }
            if (equipment != null) {
                val id = driver.putPermanentOnBattlefield(owner, equipment.name)
                driver.giveColorlessMana(owner, 1)
                driver.submitSuccess(ActivateAbility(owner, id, equipment.script.activatedAbilities.single().id,
                    listOf(ChosenTarget.Permanent(target))))
                driver.bothPass().error shouldBe null
            } else {
                driver.addComponent(target, HexproofFromComponent(colors = setOf(Color.RED, Color.BLUE)))
            }
            val switch = driver.putCardInHand(owner, Switcheroo.name)
            val exchange = driver.putCreatureOnBattlefield(other, "Hill Giant")
            driver.giveMana(owner, Color.BLUE, 5)

            val sources = listOf(owner, other).associateWith { actor ->
                val shock = driver.putCardInHand(actor, Shock.name)
                val growth = driver.putCardInHand(actor, "Giant Growth")
                driver.giveMana(actor, Color.RED, 1)
                driver.giveMana(actor, Color.GREEN, 1)
                val sorcerer = driver.putCreatureOnBattlefield(actor, ProdigalSorcerer.name)
                driver.removeSummoningSickness(sorcerer)
                val chosen = listOf(ChosenTarget.Permanent(target))
                listOf(CastSpell(actor, shock, chosen), ActivateAbility(actor, sorcerer,
                    ProdigalSorcerer.script.activatedAbilities.single().id, chosen), CastSpell(actor, growth, chosen))
            }
            fun observe(state: GameState, controller: EntityId) = assertSoftly {
                val processor = ActionProcessor(driver.services)
                for ((actor, actions) in sources) {
                    // Give each player the same empty-stack snapshot for an independent announcement.
                    val boundary = state.copy(priorityPlayerId = actor)
                    val offers = driver.services.legalActionEnumerator.enumerate(boundary, actor)
                    for ((index, action) in actions.withIndex()) {
                        val listed = offers.any { it.affordable && sameSource(it.action, action) &&
                            target in it.validTargets.orEmpty() }
                        val result = processor.process(boundary, action).result
                        val accepted = result.error == null
                        val expected = when (protection) {
                            TargetProtection.HEXPROOF -> actor == controller
                            TargetProtection.QUALIFIED -> actor == controller || index == 2
                            TargetProtection.SHROUD -> false
                        }
                        withClue("controller=$controller actor=$actor action=${action::class.simpleName} " +
                            "listed=$listed accepted=$accepted error=${result.error}") {
                            (listed to accepted) shouldBe (expected to expected)
                            if (!accepted) {
                                result.state shouldBe boundary
                                result.events shouldBe emptyList()
                            }
                        }
                    }
                }
            }

            observe(driver.state, owner)
            if (protection == TargetProtection.SHROUD) {
                // Switcheroo itself targets. It must reject a shrouded target even from its controller.
                val cast = driver.castSpell(owner, switch, targets = listOf(target, exchange))
                cast.error.orEmpty().contains("shroud") shouldBe true
                return@test
            }
            driver.castSpell(owner, switch, targets = listOf(target, exchange)).error shouldBe null
            driver.bothPass().error shouldBe null
            driver.state.getEntity(target)?.get<ControllerComponent>()?.playerId shouldBe owner
            driver.state.projectedState.getController(target) shouldBe other
            if (protection == TargetProtection.HEXPROOF)
                driver.state.projectedState.hasKeyword(target, Keyword.HEXPROOF) shouldBe true
            observe(driver.state, other)
        }
    }

    test("a legal Shock can fizzle when control changes while it waits on the stack") {
        val (driver, owner, other, target) = targetingGame()
        val helm = driver.putPermanentOnBattlefield(owner, ChampionsHelm.name)
        driver.putPermanentOnBattlefield(owner, VedalkenOrrery.name)
        driver.giveColorlessMana(owner, 1)
        driver.submitSuccess(ActivateAbility(owner, helm, ChampionsHelm.script.activatedAbilities.single().id,
            listOf(ChosenTarget.Permanent(target))))
        driver.bothPass().error shouldBe null
        val exchange = driver.putCreatureOnBattlefield(other, "Hill Giant")
        val shock = driver.putCardInHand(owner, Shock.name)
        val switch = driver.putCardInHand(owner, Switcheroo.name)
        driver.giveMana(owner, Color.RED, 1)
        driver.giveMana(owner, Color.BLUE, 5)
        driver.castSpell(owner, shock, targets = listOf(target)).error shouldBe null
        driver.castSpell(owner, switch, targets = listOf(target, exchange)).error shouldBe null
        driver.bothPass().error shouldBe null
        driver.state.projectedState.getController(target) shouldBe other
        val resolved = driver.bothPass()
        resolved.error shouldBe null
        resolved.events.filterIsInstance<SpellFizzledEvent>().single().spellEntityId shouldBe shock
        resolved.events.filterIsInstance<DamageDealtEvent>() shouldBe emptyList()
    }
})

private enum class TargetProtection { HEXPROOF, QUALIFIED, SHROUD }

private data class TargetingGame(val driver: GameTestDriver, val owner: EntityId, val other: EntityId, val target: EntityId)

private fun targetingGame(): TargetingGame {
    val driver = GameTestDriver()
    driver.registerCards(TestCards.all + listOf(ChampionsHelm, LightningGreaves, KrenkoMobBoss, Switcheroo, Shock,
        ProdigalSorcerer, VedalkenOrrery))
    driver.initMirrorMatch(deck = Deck.of("Island" to 40), skipMulligans = true, startingPlayer = 0)
    driver.passPriorityUntil(Step.PRECOMBAT_MAIN)
    val owner = driver.player1
    return TargetingGame(driver, owner, driver.player2, driver.putCreatureOnBattlefield(owner, KrenkoMobBoss.name))
}

private fun sameSource(offer: GameAction, chosen: GameAction): Boolean = when (chosen) {
    is CastSpell -> (offer as? CastSpell)?.cardId == chosen.cardId
    is ActivateAbility -> offer is ActivateAbility && offer.sourceId == chosen.sourceId && offer.abilityId == chosen.abilityId
    else -> false
}
