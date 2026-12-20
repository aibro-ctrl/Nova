package ai.nova.core.assistant

/**
 * Кухня: рецепт из заметок, своей книги или интернета, пошаговая готовка, пересчёт порций
 * и продолжение готовки после перезапуска.
 * Вынесено из движка: это самый большой обработчик реплик, и он живёт отдельно от маршрутизации.
 */

internal suspend fun AssistantEngine.cookingTurn(text: String, cfg: AssistantSettings): AssistantReply? {
    val active = cook
    if (active != null && java.time.Duration.between(cookAt, time.now()) > java.time.Duration.ofMinutes(60)) cook = null
    val session = cook
    if (session == null) {
        // Ответ на «Добавить всё в покупки и провести по шагам?»
        val offer = recipeOffer?.takeIf { java.time.Duration.between(recipeOfferAt, time.now()) <= java.time.Duration.ofMinutes(30) }
        if (recipeOffer != null && offer == null) recipeOffer = null
        if (offer != null) {
            when {
                ai.nova.core.skills.Cuisine.wantsShopping(text) -> { recipeOffer = null; return offerDish(offer, cfg, shopping = true, steps = false) }
                ai.nova.core.skills.Cuisine.wantsSteps(text) -> { recipeOffer = null; return offerDish(offer, cfg, shopping = false, steps = true) }
                ai.nova.core.skills.Cuisine.agrees(text) -> { recipeOffer = null; return offerDish(offer, cfg, shopping = true, steps = true) }
                LocalCommandParser.isNo(text) -> {
                    recipeOffer = null
                    return AssistantReply("Хорошо. Скажите «помоги приготовить ${offer.title}», когда будете готовы.")
                }
            }
        }
        // «Пересчитай на 6 порций» — к показанному рецепту.
        ai.nova.core.skills.Cuisine.servingsRequest(text)?.let { servings ->
            val target = recipeOffer ?: rememberedRecipe()?.takeIf { it.servings > 0 }
            if (target != null) return recalcRecipe(target, servings, cfg)
        }
        // «Продолжим готовить» после перезапуска приложения: поднимаем сохранённую сессию.
        val continues = ai.nova.core.skills.Cuisine.wantsSteps(text) || AssistantEngine.CONTINUE_COOKING.containsMatchIn(text)
        val namesDish = ai.nova.core.skills.Cuisine.ask(text) != null ||
            !ai.nova.core.skills.Cooking.startDish(text).isNullOrBlank()
        if (continues && !namesDish) {
            restoreCooking()?.let { return it }
            // Просят продолжить готовку, а готовки нет: отвечаем сами, а не «модель не ответила».
            if (ai.nova.core.skills.Cuisine.wantsResume(text)) {
                return AssistantReply("Сейчас мы ничего не готовим. Скажите «помоги приготовить борщ» — найду рецепт и проведу по шагам.")
            }
        }
        // «Как приготовить плов», «что нужно для теста на хлеб», «из чего готовят борщ»
        ai.nova.core.skills.Cuisine.ask(text)?.let { ask ->
            val found = findRecipe(ask.dish)
            if (found != null) return recipeCard(found, cfg)
            // «Рецепт вафель» и «найди рецепт вафель» — явная просьба о рецепте, даже если он не нашёлся:
            // говорим об этом сами, а не открываем браузер и не отвечаем «не умею».
            if (ask.strong || text.contains("рецепт", ignoreCase = true)) {
                return AssistantReply(
                    "Не нашла рецепт «${ask.dish}» ни в заметках, ни в интернете. Попробуйте назвать блюдо иначе " +
                        "или продиктуйте рецепт заметкой: «запиши заметку рецепт ${ask.dish}: ингредиенты — …, сначала …, потом …».",
                )
            }
        }
        // Спросили «Что готовим?» — следующая короткая фраза и есть название блюда.
        val asked = cookAskedAt?.let { java.time.Duration.between(it, time.now()) <= java.time.Duration.ofMinutes(3) } == true
        cookAskedAt = null
        val dish = ai.nova.core.skills.Cooking.startDish(text)
            ?: (if (asked && !localParser.startsWithCommand(text) && text.trim().split(Regex("\\s+")).size <= 4 && !LocalCommandParser.isNo(text)) text.trim().trimEnd('.', '!', '?') else null)
            ?: return null
        val policy = cfg.lockPolicy ?: if (cfg.locked) LockPolicy.SAFE else null
        if (policy != null && !policy.view) return AssistantReply("Разблокируйте телефон — рецепты без разблокировки не открываю.")
        if (dish.isEmpty()) { cookAskedAt = time.now(); return AssistantReply("Что готовим? Скажите название блюда — рецепт должен быть в заметках.", awaitingAnswer = true) }
        val recipe = findRecipe(dish)
            ?: return AssistantReply("Рецепта «$dish» нет ни в заметках, ни в моей книге рецептов. Скажите «найди рецепт $dish» — поищу в интернете, или продиктуйте его заметкой.")
        if (recipe.steps.isEmpty()) return AssistantReply("Для «$dish» я нашла ингредиенты, но без шагов. Продиктуйте шаги заметкой — тогда проведу по ним.")
        val s = ai.nova.core.skills.CookingSession(recipe.toRecipe())
        cook = s; cookAt = time.now()
        saveCooking(recipe, s, ai.nova.core.data.CookingState.WAITING_FOR_USER)
        return AssistantReply(s.intro(), expectFollowUp = true)
    }
    // «Пересчитай на 2 порции» прямо во время готовки: количества новые, шаги те же.
    ai.nova.core.skills.Cuisine.servingsRequest(text)?.let { servings ->
        val current = rememberedRecipe() ?: return@let
        val scaled = current.scaled(servings)
        rememberRecipe(scaled)
        val moved = ai.nova.core.skills.CookingSession(scaled.toRecipe(), startIndex = session.index)
        cook = moved; cookAt = time.now()
        saveCooking(scaled, moved, ai.nova.core.data.CookingState.WAITING_FOR_USER)
        return AssistantReply(
            "Пересчитала на ${RuFormat.count(servings, "порцию", "порции", "порций")}. Продолжаем. " +
                moved.current() + " Скажите «дальше», когда сделаете.",
            expectFollowUp = true,
        )
    }
    val cmd = ai.nova.core.skills.Cooking.command(text) ?: return null
    cookAt = time.now()
    return when (cmd) {
        ai.nova.core.skills.CookingCommand.Stop -> {
            finishCooking(ai.nova.core.data.CookingState.CANCELLED)
            cook = null
            AssistantReply("Хорошо, закончили готовить.", endsDialog = true)
        }
        ai.nova.core.skills.CookingCommand.Next -> AssistantReply(session.next(), expectFollowUp = !session.finished, endsDialog = session.finished).also {
            if (session.finished) finishCooking(ai.nova.core.data.CookingState.COMPLETED) else touchCooking(session)
            if (session.finished) cook = null
        }
        ai.nova.core.skills.CookingCommand.Repeat -> AssistantReply(if (session.finished) "Блюдо готово!" else session.current(), expectFollowUp = true)
        ai.nova.core.skills.CookingCommand.Back -> AssistantReply(session.back(), expectFollowUp = true).also { touchCooking(session) }
        ai.nova.core.skills.CookingCommand.Ingredients -> AssistantReply(session.ingredients(), expectFollowUp = true)
        is ai.nova.core.skills.CookingCommand.Go -> AssistantReply(session.go(cmd.step), expectFollowUp = true).also { touchCooking(session) }
        ai.nova.core.skills.CookingCommand.Timer -> {
            val sec = session.timerSeconds() ?: return AssistantReply("В этом шаге времени нет. Скажите, например: «таймер на 10 минут».", expectFollowUp = true)
            turns.execute(AssistantPlan("", listOf(AssistantAction.Device(DeviceCommand.Timer(sec, session.recipe.title)))), usedAI = false, offline = false, name = cfg.assistantName)
                .copy(expectFollowUp = true)
        }
    }
}

/** Рецепт блюда: заметки → своя книга рецептов → интернет (Википедия, Викиучебник). */
internal suspend fun AssistantEngine.findRecipe(dish: String): ai.nova.core.skills.KitchenRecipe? {
    val name = dish.trim()
    if (name.isEmpty()) return null
    ai.nova.core.skills.Cooking.find(notes.all(), name)?.let { note ->
        val r = ai.nova.core.skills.Cooking.parse(note)
        if (r.steps.isNotEmpty()) {
            val ings = r.ingredients?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            return rememberRecipe(ai.nova.core.skills.KitchenRecipe.of(r.title, ings, r.steps, source = "заметка"))
        }
    }
    ai.nova.core.skills.Cuisine.book(name)?.let { return rememberRecipe(it) }
    // Уже находили раньше — берём из базы, не ходим в интернет повторно.
    runCatching { cooking?.recipeByTitle(name) }.getOrNull()?.let { return it }
    return skills?.recipe(name)?.let { rememberRecipe(it) }
}

/** Рецепт сохраняем: пересчёт порций и «продолжим готовить» работают без повторного поиска. */
internal suspend fun AssistantEngine.rememberRecipe(recipe: ai.nova.core.skills.KitchenRecipe): ai.nova.core.skills.KitchenRecipe {
    runCatching { cooking?.saveRecipe(recipe) }
    return recipe
}

/** Последний показанный рецепт: из предложения или из сохранённой сессии. */
internal suspend fun AssistantEngine.rememberedRecipe(): ai.nova.core.skills.KitchenRecipe? {
    recipeOffer?.let { return it }
    val record = cookRecord ?: runCatching { cooking?.activeSession() }.getOrNull() ?: return null
    return runCatching { cooking?.recipe(record.recipeId) }.getOrNull()
}

/** «Пересчитай на 6 порций»: количества умножаются, рецепт заменяется пересчитанным. */
internal suspend fun AssistantEngine.recalcRecipe(
    recipe: ai.nova.core.skills.KitchenRecipe,
    servings: Int,
    cfg: AssistantSettings,
): AssistantReply {
    val scaled = recipe.scaled(servings)
    rememberRecipe(scaled)
    recipeOffer = scaled; recipeOfferAt = time.now()
    val porций = RuFormat.count(servings, "порцию", "порции", "порций")
    val list = if (scaled.ingredients.isEmpty()) "" else " Вам понадобится: " + scaled.ingredientTexts.joinToString(", ") + "."
    return AssistantReply(
        "Пересчитала на $porций. ${scaled.title.replaceFirstChar { it.uppercase() }}.$list " +
            "Добавить в покупки и провести по шагам?",
        awaitingAnswer = true, expectFollowUp = true,
        entity = ai.nova.core.agent.AgentEntity.recipe(scaled.title, scaled.ingredientTexts, scaled.steps),
    )
}

/** Сохранить начало готовки: после перезапуска «продолжим» поднимет этот шаг. */
internal suspend fun AssistantEngine.saveCooking(
    recipe: ai.nova.core.skills.KitchenRecipe,
    session: ai.nova.core.skills.CookingSession,
    state: ai.nova.core.data.CookingState,
) {
    val store = cooking ?: return
    val recipeId = runCatching { store.saveRecipe(recipe) }.getOrNull() ?: return
    val record = ai.nova.core.data.CookingSessionRecord(
        id = cookRecord?.id ?: ai.nova.core.util.Ids.newId(),
        recipeId = recipeId,
        title = recipe.title,
        stepIndex = session.index,
        state = state,
        updatedAt = time.now().toEpochMilli(),
    )
    cookRecord = record
    runCatching { store.saveSession(record) }
}

/** Шаг сменился — запоминаем, на чём остановились. */
internal suspend fun AssistantEngine.touchCooking(session: ai.nova.core.skills.CookingSession) {
    val record = cookRecord ?: return
    val updated = record.copy(
        stepIndex = session.index,
        state = ai.nova.core.data.CookingState.WAITING_FOR_USER,
        updatedAt = time.now().toEpochMilli(),
    )
    cookRecord = updated
    runCatching { cooking?.saveSession(updated) }
}

internal suspend fun AssistantEngine.finishCooking(state: ai.nova.core.data.CookingState) {
    val record = cookRecord ?: return
    cookRecord = null
    runCatching { cooking?.closeSession(record.id, state) }
}

/** «Продолжим готовить» после перезапуска: поднимаем рецепт и шаг из базы. */
internal suspend fun AssistantEngine.restoreCooking(): AssistantReply? {
    val store = cooking ?: return null
    val record = cookRecord ?: runCatching { store.activeSession() }.getOrNull() ?: return null
    if (!record.state.active) return null
    // Брошенная вчера готовка не должна перехватывать «дальше» в других темах.
    val age = time.now().toEpochMilli() - record.updatedAt
    if (age > AssistantEngine.COOKING_RESUME_TTL) {
        runCatching { store.closeSession(record.id, ai.nova.core.data.CookingState.CANCELLED) }
        return null
    }
    val recipe = runCatching { store.recipe(record.recipeId) }.getOrNull() ?: return null
    if (recipe.steps.isEmpty()) return null
    val session = ai.nova.core.skills.CookingSession(recipe.toRecipe(), startIndex = record.stepIndex)
    cook = session; cookAt = time.now(); cookRecord = record
    recipeOffer = null
    return AssistantReply("Продолжаем: ${recipe.title}. ${session.current()}", expectFollowUp = true)
}

/**
 * «Нова, у меня идея» — сама фраза идеи не названа, поэтому спрашиваем и записываем следующую.
 * Без этого команда уходила в «не поняла»: разбор идеи требовал текст сразу.
 */

internal suspend fun AssistantEngine.recipeCard(recipe: ai.nova.core.skills.KitchenRecipe, cfg: AssistantSettings): AssistantReply {
    recipeOffer = recipe; recipeOfferAt = time.now()
    rememberRecipe(recipe)
    val title = recipe.title.replaceFirstChar { it.uppercase() }
    val list = if (recipe.ingredients.isEmpty()) "" else " Вам понадобится: " + recipe.ingredientTexts.joinToString(", ") + "."
    val steps = RuFormat.count(recipe.steps.size, "шаг", "шага", "шагов")
    val portions = " На ${RuFormat.count(recipe.servings, "порцию", "порции", "порций")}."
    return AssistantReply(
        "$title.$list$portions Шагов: $steps. Добавить всё в список покупок и провести вас по шагам? " +
            "Скажите «на 6 порций» — пересчитаю.",
        awaitingAnswer = true, expectFollowUp = true,
        entity = ai.nova.core.agent.AgentEntity.recipe(recipe.title, recipe.ingredientTexts, recipe.steps),
    )
}

/** Ответ на предложение рецепта: покупки и (или) пошаговая готовка. */
internal suspend fun AssistantEngine.offerDish(
    recipe: ai.nova.core.skills.KitchenRecipe,
    cfg: AssistantSettings,
    shopping: Boolean,
    steps: Boolean,
): AssistantReply {
    val policy = cfg.lockPolicy ?: if (cfg.locked) LockPolicy.SAFE else null
    if (policy != null && !policy.view) return AssistantReply("Разблокируйте телефон — рецепты без разблокировки не открываю.")
    val parts = ArrayList<String>()
    var changed = false
    if (shopping && recipe.ingredients.isNotEmpty()) {
        // Количества уходят в список покупок вместе с ингредиентами: «рис — 500 г».
        val added = turns.execute(
            AssistantPlan(
                "",
                listOf(AssistantAction.AddToList(ai.nova.core.model.ShoppingItem.DEFAULT_LIST, recipe.ingredientTexts, source = recipe.title)),
            ),
            usedAI = false, offline = false, name = cfg.assistantName,
        )
        parts += added.text
        changed = added.changedData
    }
    if (!steps) {
        // Ингредиенты только что прозвучали в карточке рецепта — второй раз их не перечитываем.
        if (recipe.ingredients.isEmpty()) parts += "Для «${recipe.title}» отдельного списка ингредиентов нет."
        return AssistantReply(
            parts.joinToString(" ") + " Скажите «помоги приготовить ${recipe.title}», когда начнёте.",
            expectFollowUp = true, changedData = changed,
        )
    }
    val session = ai.nova.core.skills.CookingSession(recipe.toRecipe())
    cook = session; cookAt = time.now()
    saveCooking(recipe, session, ai.nova.core.data.CookingState.WAITING_FOR_USER)
    // Ингредиенты уже назвали — не повторяем их в шагах.
    val total = RuFormat.count(recipe.steps.size, "шаг", "шага", "шагов")
    val timer = session.timerSeconds()?.let { " Скажите «таймер» — поставлю на ${DevicePhrases.describeDuration(it)}." }.orEmpty()
    parts += "Готовим: ${recipe.title}. Всего $total. Говорите «дальше», «повтори» или «назад». Шаг 1. ${recipe.steps.first()}$timer"
    return AssistantReply(parts.joinToString(" "), expectFollowUp = true, changedData = changed)
}
