package com.unciv.logic.automation.civilization

import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomacyManager
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.logic.city.City
import com.unciv.models.ruleset.Building.BuildingType
import com.unciv.models.ruleset.nation.PersonalityValue
import com.unciv.models.ruleset.tech.Technology
import com.unciv.models.ruleset.tile.ResourceType
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.stats.Stat
import yairm210.purity.annotations.Readonly
import kotlin.random.Random

/**
 *  Optional AI behaviour that imitates how people play.
 *
 *  Everything here is controlled by the "Human-like AI" fields in [ModConstants][com.unciv.models.ModConstants],
 *  which default to "off" - the default AI is unchanged unless a mod sets them.
 */
object HumanlikeAutomation {

    /** An AI remembering old wrongs won't act on them until it has at least this fraction of the target's strength */
    private const val REVENGE_MIN_STRENGTH_RATIO = 1f
    private const val MAX_GRUDGE_MOTIVATION = 15f
    private const val MAX_OPPORTUNISM_MOTIVATION = 5f
    /** Undefended cities only tempt an AI with at least this multiple of the target's strength */
    private const val OPPORTUNISM_MIN_STRENGTH_RATIO = 1.2f
    /** Research goals are compared as if each took this many extra turns, so distant goals can compete with cheap ones */
    private const val RESEARCH_GOAL_PATIENCE_TURNS = 15
    /** Goals are re-evaluated after this many techs, so the AI can react to e.g. a war breaking out */
    private const val MAX_QUEUED_TECHS = 2

    /** How useful buildings for a stat usually are, before considering the leader's personality */
    @Readonly
    private fun getStatImportance(stat: Stat, isUnhappy: Boolean) = when (stat) {
        Stat.Happiness -> if (isUnhappy) 3f else 1.3f
        Stat.Science -> 1.5f
        Stat.Production, Stat.Food -> 1.3f
        Stat.Gold, Stat.Culture -> 0.8f
        Stat.Faith -> 0.5f
    }

    private val grudges = listOf(
        DiplomaticModifiers.CapturedOurCities,
        DiplomaticModifiers.DeclaredWarOnUs,
        DiplomaticModifiers.BetrayedDeclarationOfFriendship,
        DiplomaticModifiers.BetrayedDefensivePact,
    )

    /**
     *  A factor around 1 expressing how much [civInfo] "just likes" the choice identified by [key].
     *  Stays the same for the entire game, but differs between civs and between games.
     */
    @Readonly
    fun getTaste(civInfo: Civilization, key: String): Float {
        val variation = civInfo.gameInfo.ruleset.modOptions.constants.aiDecisionVariation.coerceIn(0f, 0.9f)
        if (variation == 0f) return 1f
        val seed = "${civInfo.gameInfo.gameId}/${civInfo.civID}/$key".hashCode()
        return 1f + variation * (Random(seed).nextFloat() * 2 - 1)
    }

    //region War

    /** Additional motivation to attack someone who wronged us in the past - but only once we're strong enough to do something about it */
    @Readonly
    fun getGrudgeMotivation(diplomacyManager: DiplomacyManager, strengthRatio: Float): Float {
        val weight = diplomacyManager.civInfo.gameInfo.ruleset.modOptions.constants.aiGrudgeWeight
        if (weight == 0f || strengthRatio < REVENGE_MIN_STRENGTH_RATIO) return 0f
        // CapturedOurCities can be positive if they liberated a city for us
        val wrongs = grudges.sumOf { -diplomacyManager.getModifier(it).coerceAtMost(0f).toDouble() }.toFloat()
        return (wrongs / 5f).coerceAtMost(MAX_GRUDGE_MOTIVATION) * weight
    }

    /** Additional (or reduced) motivation to attack depending on how well [targetCities] are guarded, as far as we can see */
    @Readonly
    fun getOpportunismMotivation(civInfo: Civilization, targetCities: Collection<City>, strengthRatio: Float): Float {
        val weight = civInfo.gameInfo.ruleset.modOptions.constants.aiOpportunismWeight
        if (weight == 0f) return 0f
        val visibleCities = targetCities.distinct().filter { it.getCenterTile().isVisible(civInfo) }
        if (visibleCities.isEmpty()) return 0f
        val averageDefenders = visibleCities.map { city ->
            var defenders = 0
            city.getCenterTile().forEachTileInDistance(2) {
                val unit = it.militaryUnit
                if (unit != null && unit.civ == city.civ && unit.isVisibleTo(civInfo)) defenders++
            }
            defenders
        }.average().toFloat()
        // No defenders: full bonus. Two per city: neutral. Four or more: full malus.
        val motivation = (1f - averageDefenders / 2).coerceAtLeast(-1f) * MAX_OPPORTUNISM_MOTIVATION * weight
        // An open door is no reason to start a war we can't win
        return if (strengthRatio < OPPORTUNISM_MIN_STRENGTH_RATIO) motivation.coerceAtMost(0f) else motivation
    }

    //endregion
    //region Research

    /**
     *  Chooses a technology worth working towards, up to `aiResearchGoalDepth` columns ahead.
     *  @return The next techs to research to get there, or an empty list if there is no preference
     */
    fun chooseResearchPath(civInfo: Civilization): List<Technology> {
        val ruleset = civInfo.gameInfo.ruleset
        val depth = ruleset.modOptions.constants.aiResearchGoalDepth
        if (depth <= 0) return emptyList()

        val researchable = ruleset.technologies.values.filter { civInfo.tech.canBeResearched(it.name) }
        val firstColumn = researchable.minOfOrNull { it.column!!.columnNumber } ?: return emptyList()

        val techValues = getTechValues(civInfo)
        val patience = RESEARCH_GOAL_PATIENCE_TURNS * civInfo.stats.statsForNextTurn.science.coerceAtLeast(1f)

        fun scorePath(path: List<Technology>): Float {
            val value = path.sumOf { techValues[it.name]!!.toDouble() }.toFloat()
            val cost = path.sumOf { civInfo.tech.remainingScienceToTech(it.name) }
            return value / (cost + patience)
        }

        val bestPath = ruleset.technologies.values.asSequence()
            .filter { !civInfo.tech.isResearched(it.name) && !it.isContinuallyResearchable() }
            .filter { it.column!!.columnNumber < firstColumn + depth }
            .map { it to civInfo.tech.getRequiredTechsToDestination(it) }
            // A weight of 0 means a modder does not want the AI to choose this
            .filter { (_, path) -> path.isNotEmpty() && path.all { it.getWeightForAiDecision(civInfo.state) > 0f } }
            .maxByOrNull { (goal, path) -> scorePath(path) * getTaste(civInfo, goal.name) }
            ?.second ?: return emptyList()
        return bestPath.take(MAX_QUEUED_TECHS)
    }

    /** How much we'd like to have each technology, judged by what it unlocks for us in our current situation */
    private fun getTechValues(civInfo: Civilization): Map<String, Float> {
        val ruleset = civInfo.gameInfo.ruleset
        val personality = civInfo.getPersonality()
        val values = HashMap<String, Float>()
        for (tech in ruleset.technologies.values)
            values[tech.name] = 1f + 0.5f * tech.uniqueObjects.count { !it.isHiddenToUsers() }.coerceAtMost(2)
        fun addValue(techs: Iterable<String>, value: Float) {
            for (tech in techs) if (tech in values) values[tech] = values[tech]!! + value
        }

        val isUnhappy = civInfo.getHappiness() < 5
        for (building in ruleset.buildings.values) {
            if (civInfo.getEquivalentBuilding(building) != building || building.hasUnique(UniqueType.Unbuildable)) continue
            if (building.type == BuildingType.Wonder && civInfo.gameInfo.getCities().any { it.cityConstructions.isBuilt(building.name) })
                continue // Too late
            val statValue = Stat.entries.filter { building.isStatRelated(it) }.maxOfOrNull {
                personality.scaledFocus(PersonalityValue[it]) * getStatImportance(it, isUnhappy)
            } ?: 0.5f
            // Someone else may finish a wonder first
            addValue(building.requiredTechs().asIterable(), if (building.type == BuildingType.Wonder) statValue / 2 else statValue)
        }

        val ownedStrength = civInfo.units.getCivUnits().filter { it.isMilitary() }.maxOfOrNull { it.baseUnit.getForceEvaluation() } ?: 0
        val warFactor = if (civInfo.isAtWar()) 2f else 1f
        for (unit in ruleset.units.values) {
            if (civInfo.getEquivalentUnit(unit) != unit || !unit.isMilitary || unit.hasUnique(UniqueType.Unbuildable)) continue
            addValue(unit.requiredTechs().asIterable(), getUnitValue(unit, ownedStrength) * personality.scaledFocus(PersonalityValue.Military) * warFactor)
        }

        // Unused resources within our borders
        val unimprovedResources = civInfo.cities.asSequence().flatMap { it.getTiles() }
            .filter { it.resource != null && it.improvement == null && civInfo.canSeeResource(it.tileResource) }
            .map { it.tileResource!! }.toSet()
        for (resource in unimprovedResources) {
            val techs = resource.getImprovements().mapNotNull { ruleset.tileImprovements[it]?.techRequired }.distinct()
            // If any improvement is already available then we don't need another tech for that
            if (techs.isEmpty() || techs.any { civInfo.tech.isResearched(it) }) continue
            addValue(techs, if (resource.resourceType == ResourceType.Luxury) 3f else 1.5f)
        }

        for (tech in ruleset.technologies.values)
            values[tech.name] = values[tech.name]!! * tech.getWeightForAiDecision(civInfo.state)
        return values
    }

    @Readonly
    private fun getUnitValue(unit: BaseUnit, ownedStrength: Int): Float {
        val isStrongerThanOurs = unit.getForceEvaluation() > ownedStrength
        return (if (isStrongerThanOurs) 1f else 0.1f) + (if (unit.uniqueTo != null) 1f else 0f)
    }

    //endregion
}
