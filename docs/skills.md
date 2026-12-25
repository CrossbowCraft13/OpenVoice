# Adding a skill

A skill answers something the built-in commands don't cover. Create a class in the `skill` package:

```kotlin
class GreetingSkill : Skill {
    override val name = "Greeting"
    override val example = "Good morning"

    override suspend fun answer(said: String): String? =
        if (said.startsWith("good morning", ignoreCase = true)) "Good morning! Ready when you are." else null
}
```

Then add it to `Skills.all` in `Skill.kt`. Return `null` when the sentence isn't meant for the skill, so the next one gets a turn. The example appears when the user asks for help.

Skills are part of the app. OpenVoice does not load code from elsewhere.
