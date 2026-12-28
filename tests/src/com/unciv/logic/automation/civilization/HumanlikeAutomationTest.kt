package com.unciv.logic.automation.civilization

import com.badlogic.gdx.Gdx
import com.unciv.logic.automation.unit.BattleHelper
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.models.metadata.BaseRuleset
import com.unciv.models.ruleset.Ruleset
import com.unciv.models.ruleset.RulesetCache
import com.unciv.models.ruleset.tech.Technology
import com.unciv.models.ruleset.validation.RulesetErrorSeverity
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class HumanlikeAutomationTest {
    private val testGame = TestGame()
    private val constants get() = testGame.ruleset.modOptions.constants
    private lateinit var civ: Civilization
    private lateinit var enemy: Civilization

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(8)
        testGame.gameInfo.gameId = "fixed for reproducible tastes"
        civ = testGame.addCiv()
        enemy = testGame.addCiv()
        testGame.addCity(civ, testGame.tileMap[0,0])
        testGame.addCity(enemy, testGame.tileMap[5,0])
        civ.diplomacyFunctions.makeCivilizationsMeet(enemy)
    }

    @Test
    fun `everything is off by default`() {
        assertEquals(1f, HumanlikeAutomation.getTaste(civ, "Library"), 0f)
        assertTrue(HumanlikeAutomation.chooseResearchPath(civ).isEmpty())
        val diplomacy = civ.getDiplomacyManager(enemy)!!
        diplomacy.addModifier(DiplomaticModifiers.CapturedOurCities, -50f)
        assertEquals(0f, HumanlikeAutomation.getGrudgeMotivation(diplomacy, 5f), 0f)
        assertEquals(0f, HumanlikeAutomation.getOpportunismMotivation(civ, enemy.cities, 2f), 0f)
    }

    @Test
    fun `tastes are stable, bounded, and differ between civs`() {
        constants.aiDecisionVariation = 0.2f
        val keys = testGame.ruleset.buildings.keys
        val ours = keys.map { HumanlikeAutomation.getTaste(civ, it) }
        assertEquals(ours, keys.map { HumanlikeAutomation.getTaste(civ, it) })
        assertNotEquals(ours, keys.map { HumanlikeAutomation.getTaste(enemy, it) })
        assertTrue(ours.all { it in 0.8f..1.2f })
    }

    @Test
    fun `research path starts with something researchable and stays in order`() {
        constants.aiResearchGoalDepth = 4
        repeat(30) {
            val path = HumanlikeAutomation.chooseResearchPath(civ)
            assertTrue(path.isNotEmpty())
            for (tech in path) {
                assertTrue("${tech.name} should be researchable", civ.tech.canBeResearched(tech.name))
                civ.tech.addTechnology(tech.name)
            }
        }
    }

    @Test
    fun `research goal respects a modded AI weight of 0`() {
        constants.aiResearchGoalDepth = 4
        val original = HumanlikeAutomation.chooseResearchPath(civ).first()
        // Technologies are shared with the RulesetCache, so replace instead of changing it
        testGame.ruleset.technologies[original.name] = Technology().apply {
            name = original.name
            cost = original.cost
            prerequisites = original.prerequisites
            column = original.column
            row = original.row
            uniques.add("[-100]% weight to this choice for AI decisions")
        }
        val path = HumanlikeAutomation.chooseResearchPath(civ)
        assertTrue(path.isNotEmpty())
        assertFalse(original.name in path.map { it.name })
    }

    @Test
    fun `grudges wait until we are strong enough`() {
        constants.aiGrudgeWeight = 1f
        val diplomacy = civ.getDiplomacyManager(enemy)!!
        assertEquals("No wrongs, no grudge", 0f, HumanlikeAutomation.getGrudgeMotivation(diplomacy, 5f), 0f)
        diplomacy.addModifier(DiplomaticModifiers.CapturedOurCities, -50f)
        assertEquals("Too weak", 0f, HumanlikeAutomation.getGrudgeMotivation(diplomacy, 0.5f), 0f)
        assertEquals(10f, HumanlikeAutomation.getGrudgeMotivation(diplomacy, 1.5f), 0.01f)
    }

    @Test
    fun `opportunism only uses what we can see`() {
        constants.aiOpportunismWeight = 1f
        val cityTile = enemy.cities.first().getCenterTile()
        assertFalse(cityTile.isVisible(civ))
        assertEquals(0f, HumanlikeAutomation.getOpportunismMotivation(civ, enemy.cities, 2f), 0f)

        testGame.addUnit("Scout", civ, testGame.tileMap[3,0])
        assertTrue(cityTile.isVisible(civ))
        assertTrue(HumanlikeAutomation.getOpportunismMotivation(civ, enemy.cities, 2f) > 0f)
        assertEquals("Too weak to be tempted", 0f, HumanlikeAutomation.getOpportunismMotivation(civ, enemy.cities, 1f), 0f)

        val guardedTiles = cityTile.neighbors.filter { it.isVisible(civ) }.toList()
        assertTrue("Test needs more than 2 visible defenders", guardedTiles.size > 2)
        for (tile in guardedTiles) testGame.addUnit("Warrior", enemy, tile)
        assertTrue(HumanlikeAutomation.getOpportunismMotivation(civ, enemy.cities, 2f) < 0f)
    }

    private fun warriorAttacksSwordsman(careful: Boolean): Boolean {
        constants.aiCarefulTactics = careful
        civ.getDiplomacyManager(enemy)!!.declareWar()
        val attacker = testGame.addUnit("Warrior", civ, testGame.tileMap[-3,0])
        attacker.health = 60
        val defender = testGame.addUnit("Swordsman", enemy, testGame.tileMap[-4,0])
        BattleHelper.tryAttackNearbyEnemy(GameView(testGame.gameInfo, civ).getMapUnitView(attacker))
        return defender.health < 100
    }

    @Test
    fun `default tactics attack even when it ruins the unit`() = assertTrue(warriorAttacksSwordsman(careful = false))

    @Test
    fun `careful tactics refuse to throw units away`() = assertFalse(warriorAttacksSwordsman(careful = true))

    @Test
    fun `Humanlike AI mod loads without problems`() {
        val folder = Gdx.files.local("../../exampleMods/Humanlike AI/jsons")
        val mod = Ruleset().apply { name = "Humanlike AI"; load(folder) }
        assertTrue(mod.modOptions.constants.aiCarefulTactics)
        for (base in listOf(BaseRuleset.Civ_V_GnK, BaseRuleset.Civ_V_Vanilla)) {
            val baseRuleset = RulesetCache[base.fullName]!!
            val combined = RulesetCache.getComplexRuleset(baseRuleset, listOf(mod))
            val errors = combined.getErrorList()
            assertTrue(errors.joinToString("\n") { it.text }, errors.none { it.errorSeverityToReport > RulesetErrorSeverity.OK })
            assertEquals(mod.modOptions.constants, combined.modOptions.constants)
        }
        assertEquals("Leader names must match to replace the originals",
            RulesetCache[BaseRuleset.Civ_V_GnK.fullName]!!.personalities.keys, mod.personalities.keys)
    }
}
