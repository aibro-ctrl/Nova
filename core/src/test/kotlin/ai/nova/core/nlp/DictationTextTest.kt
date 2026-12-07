package ai.nova.core.nlp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DictationTextTest {

    @Test fun emptyTextStaysEmpty() {
        assertEquals("", DictationText.format(""))
        assertEquals("", DictationText.format("   "))
    }

    @Test fun singlePhraseGetsCapitalAndDot() {
        assertEquals("Сегодня я был на встрече с клиентом.", DictationText.format("сегодня я был на встрече с клиентом"))
    }

    @Test fun existingPunctuationIsKept() {
        assertEquals("Привет! Как дела?", DictationText.format("Привет! Как дела?"))
        assertEquals("Купил хлеб, молоко и сыр.", DictationText.format("купил хлеб ,  молоко и  сыр"))
    }

    @Test fun startsSplitRunOnSpeech() {
        val text = DictationText.format("я купила хлеб и молоко потом поехала домой и приготовила ужин")
        assertEquals("Я купила хлеб и молоко. Потом поехала домой и приготовила ужин.", text)
    }

    @Test fun shortPhraseIsNotSplitOnWeakStart() {
        // «я потом пойду» — это одно предложение, а не «Я. Потом пойду».
        assertEquals("Я потом пойду.", DictationText.format("я потом пойду"))
    }

    @Test fun conjunctionBeforeStartIsNotBroken() {
        assertEquals("Я сделала уроки и потом пошла гулять.", DictationText.format("я сделала уроки и потом пошла гулять"))
    }

    @Test fun strongStartBreaksLongPhrase() {
        assertEquals(
            "Купила молоко и хлеб. Кроме того, нужно зайти в аптеку.",
            DictationText.format("купила молоко и хлеб кроме того нужно зайти в аптеку"),
        )
    }

    @Test fun introWordGetsComma() {
        assertEquals("Кстати, надо позвонить маме.", DictationText.format("кстати надо позвонить маме"))
        assertEquals("Во-первых, это быстро.", DictationText.format("во-первых это быстро"))
        assertEquals("Кроме того, нужно молоко.", DictationText.format("кроме того нужно молоко"))
    }

    @Test fun longTextBecomesParagraphs() {
        val raw = "купить молоко и хлеб на ужин сегодня вечером обязательно нужно ещё зайти в аптеку " +
            "кстати надо позвонить маме и спросить про выходные потом заехать за документами в офис " +
            "и не забыть оплатить интернет до пятницы а ещё купить корм коту"
        val text = DictationText.format(raw)
        assertTrue(text.contains("\n\n"), "должно быть несколько абзацев:\n$text")
        assertTrue(text.lines().filter { it.isNotBlank() }.size >= 2)
        assertEquals(text, DictationText.format(text), "форматирование должно быть идемпотентным")
    }

    @Test fun titleIsFirstSentence() {
        val text = DictationText.format("купить молоко и хлеб. потом заехать в аптеку")
        assertEquals("Купить молоко и хлеб", DictationText.title(text))
        assertEquals("Молоко", DictationText.title("Молоко"))
        assertEquals("Очень длинный заголовок из шести слов", DictationText.title("Очень длинный заголовок из шести слов и ещё пары"))
    }

    @Test fun dontEatMeaningfulColons() {
        assertEquals("Список покупок: молоко, хлеб.", DictationText.format("список покупок: молоко, хлеб"))
    }

    @Test fun subordinateClauseGetsComma() {
        assertEquals(
            "Я думаю, что завтра будет дождь.",
            DictationText.format("я думаю что завтра будет дождь"),
        )
        assertEquals(
            "Не пойду гулять, потому что холодно.",
            DictationText.format("не пойду гулять потому что холодно"),
        )
        assertEquals(
            "У меня есть дом, который стоит на углу.",
            DictationText.format("у меня есть дом который стоит на углу"),
        )
    }

    @Test fun parentheticalWordGetsCommasOnBothSides() {
        assertEquals(
            "Купил фрукты, например, яблоки и груши.",
            DictationText.format("купил фрукты например яблоки и груши"),
        )
    }

    @Test fun stutterAndHesitationAreRemoved() {
        assertEquals("Я не знаю, что делать.", DictationText.format("ээ я я не знаю что делать"))
        assertEquals("Пойду домой.", DictationText.format("ну пойду домой"))
    }

    @Test fun veryLongPhraseIsBrokenApart() {
        val raw = "сегодня я проснулся в семь утра сделал зарядку приготовил завтрак потом поехал на работу " +
            "и там у меня была встреча с клиентом которая длилась два часа после этого я пообедал и вернулся домой"
        val text = DictationText.format(raw)
        val sentences = text.split(Regex("""(?<=[.!?…])\s+"""))
        assertTrue(sentences.size >= 3, "длинная фраза разбита на несколько предложений:\n$text")
        assertTrue(sentences.all { it.split(' ').size <= 30 }, "ни одно предложение не осталось «кирпичом»:\n$text")
    }

    @Test fun rawSpeechInNoteIsMadeReadable() {
        val raw = "надо не забыть купить молоко и хлеб а еще зайти в аптеку за лекарствами и потом заехать за ребенком в садик"
        val polished = DictationText.polishRaw(raw)
        assertTrue(polished.contains("."), polished)
        assertEquals("Молоко и хлеб.", DictationText.polishRaw("Молоко и хлеб."), "готовый текст не трогаем")
        assertEquals("Коротко.", DictationText.polishRaw("Коротко."))
    }

    @Test fun commonRecognitionErrorsAreFixed() {
        assertEquals(
            "Вообще я сейчас не могу приду позже.",
            DictationText.format("вообщем я щас не могу прийду позже"),
        )
        assertEquals("Пожалуйста, купи молоко.", DictationText.format("пожалуста купи молоко"))
    }

    @Test fun spokenTimeBecomesClockTime() {
        assertEquals("Встреча в 7:30 утра.", DictationText.format("встреча в 7 30 утра"))
        assertEquals("Купил 2 5 кг картошки.", DictationText.format("купил 2 5 кг картошки"), "не время — не трогаем")
    }

    @Test fun assistantNameIsCapitalized() {
        assertEquals("Нова, напомни про встречу.", DictationText.format("нова напомни про встречу"))
    }

    @Test fun englishWordsSurviveDictation() {
        val out = DictationText.format("напомни завтра про meeting с командой и потом отправить invoice клиенту потому что дедлайн близко")
        assertTrue(out.contains("meeting"), out)
        assertTrue(out.contains("invoice"), out)
        assertTrue(out.contains("потому что"), out)
    }
}
