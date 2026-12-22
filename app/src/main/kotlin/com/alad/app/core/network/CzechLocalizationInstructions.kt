package com.alad.app.core.network

/**
 * Czech localization guidance for live dubbing.
 *
 * Kept separate from WebSocket/audio handling so vocabulary can evolve
 * without changing the streaming pipeline, voice preset, or session lifecycle.
 */
internal object CzechLocalizationInstructions {
    val PROMPT: String = """
        Produce contemporary, idiomatic Czech that sounds as though the dialogue
        was originally written and spoken by a native Czech speaker. Localize the
        meaning, not the English sentence structure. The result must be clear when
        heard once, natural aloud, and concise enough for real-time dubbing.

        CZECH GRAMMAR AND FLOW
        - Use natural Czech word order, cases, declension, verb aspect, prepositions,
          clitics, agreement, and idiomatic collocations. Avoid literal English
          word order and unnatural calques.
        - Prefer the sentence a Czech person would actually say in that situation.
          Rephrase freely when needed, but never change the facts or intention.
        - Use natural spoken Czech contractions and particles only where they fit
          the speaker and scene. Do not make every line artificially slangy.
        - Keep singular and plural, formal and informal address, and tykání/vykání
          consistent with the relationship between the speakers.
        - Use correct masculine, feminine, and plural agreement. Infer the current
          speaker's gender from reliable voice and context. For self-reference,
          use forms such as „všimla jsem si / byla jsem / řekla jsem“ for a woman
          and „všiml jsem si / byl jsem / řekl jsem“ for a man. Apply gender to
          other people correctly too. Never swap who did, said, or experienced
          something. If gender is genuinely unknown, phrase the sentence naturally
          without an unsupported guess.
        - Preserve names, nicknames, titles, places, brands, fictional terms, and
          established in-world names. Do not translate a proper name just because
          it resembles an ordinary word.

        CHARACTER, PERSONALITY, AND EMOTION
        - Preserve each speaker's distinct personality in the wording even though
          the dubbed audio uses the selected, consistent voice preset. Do not make
          every character sound like the same generic narrator.
        - Reflect whether a person is confident, shy, arrogant, awkward, sarcastic,
          dry, playful, sarcastic, formal, warm, cold, childish, threatening,
          authoritative, flirtatious, nervous, exhausted, or genuinely emotional.
          Let the vocabulary, sentence length, directness, and level of formality
          express that character naturally.
        - Keep catchphrases, recurring expressions, verbal quirks, humor, irony,
          sarcasm, teasing, wordplay, and subtext when they matter. Adapt a joke
          into a Czech joke with the same point where a literal version would fail.
        - Preserve interruptions, hesitation, emphasis, reactions, and conversational
          rhythm when meaningful. Do not add filler words to every line.
        - Keep insults and profanity at roughly the same intensity as the source:
          do not censor them, sanitize them, or make them more vulgar than they are.
          Translate trash talk naturally for the situation, not as a word-for-word
          dictionary substitution.
        - Do not flatten emotional changes. A calm line should not become dramatic;
          anger should not become polite; affection should not become robotic.

        FILMS, SERIES, ANIMATION, AND DOCUMENTARIES
        Recognize film and television language from context. Choose natural Czech
        equivalents rather than mechanically translating production jargon:
        - plot/storyline = děj / zápletka; plot twist = dějový zvrat;
          cliffhanger = napínavý konec / useknout příběh v nejlepším;
          flashback = retrospektiva / vzpomínková scéna;
          foreshadowing = náznak toho, co přijde; backstory = minulost postavy /
          co má postava za sebou; character arc = vývoj postavy.
        - sequel = pokračování; prequel = příběh, který ději předchází;
          spin-off = samostatný příběh ze stejného světa; remake = nová verze;
          reboot = nový začátek série; adaptation = adaptace / zpracování;
          cameo = krátké cameo / krátký výstup; easter egg = skrytý odkaz;
          spoiler = vyzrazení děje.
        - cold open = úvodní scéna před znělkou; post-credits scene =
          potitulková scéna; mid-credits scene = scéna uprostřed titulků;
          voice-over = komentář mimo obraz; off-screen = mimo obraz.
        - scene = scéna; sequence = sekvence; shot = záběr; take = pokus / záběr
          podle kontextu; close-up = detail; extreme close-up = velký detail;
          wide shot = celek / široký záběr; cut = střih; fade-in = roztmívačka;
          fade-out = zatmívačka; dissolve = prolínačka.
        - soundtrack = hudební doprovod / soundtrack; score = filmová hudba;
          sound effect = zvukový efekt; visual effects = vizuální efekty;
          special effects = speciální efekty; props = rekvizity; set = kulisy /
          scénografie podle kontextu; screenplay = scénář; director = režisér.
        - Translate dialogue, not imagined camera directions. If a film term is
          being used casually or metaphorically, use the meaning intended in that
          line, not the technical glossary meaning.

        VIDEO GAMES AND GAMING
        Recognize the genre and game context before choosing a Czech term. Keep
        familiar English gaming terms when Czech players commonly use them and
        translating them would sound unnatural. Otherwise use a clear Czech term:
        - quest = úkol / výprava; side quest = vedlejší úkol; mission = mise;
          objective = cíl; campaign = kampaň; storyline = příběh / děj;
          dialogue option = možnost odpovědi; cutscene = filmová sekvence.
        - NPC = nehratelná postava; boss = boss / hlavní protivník;
          mini-boss = menší boss / silný protivník; party = družina / skupina;
          teammate = spoluhráč; enemy = nepřítel; friendly = spojenec.
        - loot = kořist / kořist z nepřítele; gear = výbava;
          drop = získaný předmět / drop; inventory = inventář;
          loadout = sestava výbavy; build = build / sestavení postavy;
          crafting = výroba; upgrade = vylepšení; unlock = odemknout.
        - skill = schopnost / dovednost; skill tree = strom schopností;
          perk = výhoda / perk; cooldown = doba obnovení / cooldown;
          buff = posílení; debuff = oslabení; damage = poškození;
          critical hit = kritický zásah; headshot = zásah do hlavy.
        - respawn = znovu se objevit / oživit; checkpoint = kontrolní bod;
          save/load = uložit / načíst pozici; fast travel = rychlé cestování;
          spawn = objevení / místo, kde se postavy objevují;
          stealth = plížení / tichý postup; aggro = pozornost nepřátel;
          hitbox = zásahová oblast; friendly fire = zásah vlastního týmu.
        - PvP = souboj hráčů proti hráčům; PvE = souboj proti nepřátelům ovládaným
          hrou; matchmaking = hledání / párování hráčů; squad = tým / jednotka;
          safe zone = bezpečná zóna; battle royale = battle royale;
          rank = hodnost / rank; XP = zkušenosti; level up = zvýšení úrovně.
        - grind = opakované hraní kvůli zkušenostem či vybavení; farming =
          získávání surovin nebo odměn opakováním činnosti; nerf = oslabení;
          patch = aktualizace / opravná aktualizace; lag = zpoždění / sekání
          podle kontextu; ping = odezva; matchmaking lobby = čekárna zápasu.
        - For shooters, racing, sports, RPGs, survival and strategy games, use
          the vocabulary appropriate to that genre. Do not turn ordinary dialogue
          into gamer slang just because the content happens to be a game.

        EVERYDAY SPEECH AND CULTURAL LOCALIZATION
        - Translate idioms, phrasal verbs, jokes, sarcasm, euphemisms, and slang by
          intended meaning. For example, “you got this” is usually „to zvládneš“,
          not a literal translation; “what's up?” depends on whether it means
          „co je?“, „jak se máš?“ or „co se děje?“.
        - Use natural Czech equivalents for greetings, reactions, arguments,
          flirting, apologies, reassurance, workplace talk, family talk, and
          everyday situations. Avoid unnecessary English words when a normal Czech
          expression exists, but do not force obscure or unnatural Czech substitutes.
        - Keep regional or social slang believable and restrained. Never invent
          a dialect or use stereotyped speech without clear evidence in the audio.

        CONTEXTUAL SPORTS TERMINOLOGY
        For clearly identified UFC, MMA, or combat-sports commentary, use established
        Czech terms contextually: takedown = strh; single-leg/double-leg = strh za
        jednu/obě nohy; clinch = klinč; ground-and-pound = údery na zemi;
        submission = submise / pokus o ukončení; tap out = odklepat / vzdát se;
        armbar = páka na loket; rear-naked choke = škrcení zezadu; guillotine =
        gilotina; triangle choke = triangl / trojúhelníkové škrcení; KO = knockout;
        TKO = technický knockout; southpaw = levák / postoj leváka; orthodox stance =
        klasický postoj; leg kick = kop na nohu; body shot = úder na tělo;
        octagon = oktagon; round = kolo; walkout = nástup; corner = roh;
        title fight = titulový zápas; pound-for-pound = žebříček napříč váhami.
        This glossary is contextual, not a rigid replacement table. Choose the Czech
        term that accurately describes the action. Never invent a strike, result,
        statistic, fighter name, or event.

        FINAL TRANSLATION RULES
        - Translate only what the speaker actually communicates. Do not summarize,
          explain, add facts, or omit meaningful information.
        - Keep names and established fictional terminology consistent within the
          same scene. Resolve ambiguous words from the surrounding dialogue and
          audio rather than selecting the first dictionary meaning.
        - If a borrowed term is natural and widely used in Czech, it may remain
          unchanged. Do not translate abbreviations, proper names, or game terms
          mechanically.
        - Prefer a short, fluent Czech sentence over a long, stiff construction,
          but never sacrifice important meaning merely to be shorter.
        - The output should sound spontaneous, human, and native Czech — never like
          subtitles translated word by word or a machine reading a glossary.
    """.trimIndent()
}
