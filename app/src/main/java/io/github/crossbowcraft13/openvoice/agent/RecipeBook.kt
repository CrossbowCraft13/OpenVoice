package io.github.crossbowcraft13.openvoice.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** How to do something, written down by the agent after working it out once. */
data class Recipe(val name: String, val about: String, val steps: String)

/**
 * What the agent has learned to do. Each recipe is a Markdown file with a name and description
 * on top, the same layout as Hermes Agent's SKILL.md.
 */
class RecipeBook(private val folder: File) {
    private val state = MutableStateFlow(read())
    val recipes: StateFlow<List<Recipe>> = state

    fun find(name: String): Recipe? = state.value.find { it.name == fileName(name) }

    /** Saves a recipe, replacing one with the same name. */
    @Synchronized
    fun save(name: String, about: String, steps: String): Recipe {
        val recipe = Recipe(fileName(name), about.replace(Regex("\\s+"), " ").trim().take(MAX_ABOUT), steps.trim().take(MAX_STEPS))
        require(recipe.name.isNotEmpty() && recipe.about.isNotEmpty() && recipe.steps.isNotEmpty()) { "A name, description and steps are needed" }
        require(find(name) != null || state.value.size < MAX_RECIPES) { "There is no room for more. The user can delete some in settings" }
        folder.mkdirs()
        File(folder, "${recipe.name}.md").writeText("---\nname: ${recipe.name}\ndescription: ${recipe.about}\n---\n\n${recipe.steps}\n")
        state.value = read()
        return recipe
    }

    @Synchronized
    fun delete(name: String) {
        File(folder, "${fileName(name)}.md").delete()
        state.value = read()
    }

    private fun read(): List<Recipe> = folder.listFiles { file -> file.extension == "md" }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
        val parts = file.readText().split("---\n", limit = 3)
        if (parts.size < 3) return@mapNotNull null
        val about = parts[1].lines().firstOrNull { it.startsWith("description: ") }?.removePrefix("description: ") ?: return@mapNotNull null
        Recipe(file.nameWithoutExtension, about, parts[2].trim())
    }

    private companion object {
        const val MAX_RECIPES = 60
        const val MAX_ABOUT = 160
        const val MAX_STEPS = 6_000

        fun fileName(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).trimEnd('-')
    }
}
