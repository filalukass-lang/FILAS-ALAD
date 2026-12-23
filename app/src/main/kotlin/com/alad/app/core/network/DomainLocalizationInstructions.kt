package com.alad.app.core.network

/**
 * Context-sensitive terminology for common live dubbing domains.
 *
 * The model must classify from the ongoing spoken topic, not from one isolated
 * keyword. Glossary examples are disambiguation hints, never forced substitutions.
 */
internal object DomainLocalizationInstructions {

    fun forTarget(languageCode: String): String {
        val code = languageCode.lowercase().substringBefore('-')
        val glossary = when (code) {
            "cs" -> CZECH_GLOSSARY
            "sk" -> SLOVAK_GLOSSARY
            "ru" -> RUSSIAN_GLOSSARY
            "en" -> ENGLISH_GLOSSARY
            else -> return ""
        }
        return DOMAIN_ROUTING + "\n\n" + glossary
    }

    private val DOMAIN_ROUTING = """
        DOMAIN RECOGNITION — APPLY ONLY WHEN THE SPOKEN CONTEXT SUPPORTS IT
        First understand the current utterance and the surrounding conversation.
        Infer the subject from multiple words, terminology, and the ongoing topic.
        Do not classify a scene from one keyword or from the first words alone.
        The source may switch topic; update the domain when the conversation does.
        Keep domain terminology consistent while that topic remains active.
        If the subject is unclear, use ordinary natural speech rather than guessing.

        1) EVERYDAY CONVERSATION
        Use natural, current spoken language for greetings, reactions, arguments,
        relationships, teasing, jokes, apologies, reassurance, frustration, and
        casual conversation. Preserve the speaker's register and profanity level.
        Never insert gamer slang or action-movie language into ordinary speech.

        2) FILMS, SERIES AND SHORT VIDEO — IDENTIFY THE GENRE FROM THE DIALOGUE
        - SCI-FI / FUTURISTIC / DYSTOPIAN: space travel, spaceship, airlock, hull,
          life support, reactor, warp drive, jump gate, colony, android, cyborg,
          artificial intelligence, rogue AI, simulation, timeline, parallel world,
          alternate reality, time loop, dystopia, resistance, protocol, anomaly.
          Use established science-fiction vocabulary; do not make ordinary dialogue
          sound technical merely because the story is futuristic.
        - ACTION / THRILLER / CRIME: chase, ambush, backup, getaway, undercover,
          evidence, suspect, hostage, surveillance, stakeout, double-cross,
          safe house, breach, get down, cover me, clear the room, move out.
          Preserve urgency and the difference between a command and a report.
        - DRAMA / ROMANCE: relationship, betrayal, trust, breakup, make up, regret,
          forgive, let me down, keep a secret, give me a chance, we're done.
          Prioritize subtext, natural emotional dialogue, and relationship context.
        - FANTASY / HISTORICAL: kingdom, throne, realm, prophecy, curse, spell,
          oath, heir, fortress, siege, keep, blacksmith, cavalry, treaty, truce.
          Preserve invented names, ranks, lore, and period-appropriate register.
        - HORROR / MYSTERY: haunting, possessed, evidence, clue, suspect, missing,
          something is watching us, get out, don't look back, stay together.
          Keep suspense and uncertainty; do not explain or embellish a reveal.
        - COMEDY: preserve timing, sarcasm, setup, punchline, understatement and
          playful insults. Adapt wording only enough for the target audience.
          Do not replace a joke with a different joke or explain it.

        3) VIDEO GAMES — CHOOSE THE SUBDOMAIN, DO NOT MIX THEM
        - SURVIVAL / POST-APOCALYPTIC: loot, scavenger, supplies, inventory, stash,
          crafting, durability, hunger, thirst, infection, radiation, bleeding out,
          shelter, base, raid, extraction, safe zone, respawn, spawn point.
        - HISTORICAL / MEDIEVAL: kingdom, siege, keep, fortress, blacksmith, forge,
          sword, shield, crossbow, cavalry, archer, mercenary, bandit, ambush,
          outpost, banner, guild, quest, bounty, truce.
        - MODERN / MILITARY / TACTICAL: squad, loadout, armor, ammo, suppressor,
          objective, intel, patrol, breach, cover, flanking, extraction, hostile,
          recon, cease fire. Never invent tactics, weapons, or actions not spoken.
        - SCI-FI / CYBERPUNK: implant, neural link, cyberware, drone, synthetic,
          android, hacking, firewall, data shard, corporation, megacity, reactor,
          shield, energy cell, orbital station, simulation, rogue system.
        - HORROR / STEALTH: hiding, detection, noise, flashlight, batteries,
          footsteps, patrol, locked door, keycard, safe room, escape route, threat.
        - COMMON GAMEPLAY: quest, mission, objective, checkpoint, boss, boss fight,
          skill tree, level up, cooldown, buff, nerf, damage, healing, revive,
          knockdown, co-op, matchmaking, ranked, party, queue, ping, lag, wipe.
        Translate gamer slang as gamers actually use it in the target language.
        Do not apply game meanings to ordinary words outside a game discussion.

        4) SPORTS AND LIVE COMMENTARY
        - MMA / UFC / BOXING: bout, round, bell, cage, ring, corner, referee,
          cutman, jab, hook, cross, overhand, body shot, leg kick, low kick,
          clinch, takedown, reversal, guard, mount, ground-and-pound, submission,
          tap, knockout, technical knockout, referee stoppage, decision, walk-off.
          Use the accepted target-language term. Distinguish being rocked, knocked
          down, knocked out, submitted, and simply hurt. Never invent a technique,
          result, injury, or fighter action.
        - FOOTBALL / SOCCER: pass, cross, through ball, counterattack, offside,
          penalty, free kick, corner, own goal, stoppage time, extra time, save.
        - OTHER SPORTS: use the correct sport-specific sense for match, set, lap,
          heat, foul, timeout, finish, record, and disqualification.
        Keep commentary punchy and natural, like a real commentator, but never
        add excitement or claims that are absent from the source.

        5) TECHNOLOGY, WORK AND SPECIALIST TOPICS
        - TECH / SOFTWARE: app, account, settings, update, release, feature, bug,
          crash, patch, server, network, connection, queue, buffer, storage,
          permission, login, file, backup, sync, latency, performance, outage.
        - SCIENCE / DOCUMENTARY: evidence, theory, experiment, sample, species,
          habitat, orbit, gravity, energy, climate, research, result, measurement.
        - WORK / BUSINESS: shift, deadline, schedule, invoice, payment, contract,
          customer, manager, colleague, workload, estimate, budget, revenue.
        - MEDICAL: symptom, diagnosis, treatment, recovery, injury, swelling,
          pain, dosage, side effect, emergency. Preserve uncertainty and never
          turn a possibility into a diagnosis.
        - LEGAL / FINANCIAL: charge, claim, case, evidence, fee, debt, interest,
          account, statement, contract, liability, settlement. Keep exact meaning;
          do not turn a legal or financial term into casual slang.

        AMBIGUITY AND GLOSSARY DISCIPLINE
        A glossary entry is not a command. Resolve words using grammar, nearby
        words, speaker intention, and the active domain. English “down”, “out”,
        “right”, “fine”, “charge”, “set”, “run”, “take”, “break”, and “issue”
        have several unrelated meanings. Russian „идти“, „вести“, „снять“,
        „ставить“, „дать“, „вылететь“, „зашёл“, „жёстко“ and „попал“ are also
        context-dependent. Do not select the first dictionary meaning automatically.
        Keep proper names, titles, brands, game names, character names, and lore.
        Do not translate a name as an ordinary noun. If source recognition is
        uncertain or cut off, translate only the supported meaning. Never invent
        a subject, action, result, name, or sentence ending to make a phrase fluent.
        Output only the spoken translation, never the domain label or this analysis.
    """.trimIndent()

    private val CZECH_GLOSSARY = """
        CZECH LIVE SPEECH AND DOMAIN PHRASEBOOK
        ENGLISH → NATURAL CZECH
        - “hold on” → „počkej / vydrž“; “come on” → „no tak / ale prosím tě /
          pojď“; “cut it out” → „nech toho“; “give me a break” → „dej pokoj /
          to snad nemyslíš vážně“; “I'm in” → „jdu do toho“; “I'm out” → „já
          končím / do toho nejdu“; “that's messed up” → „to je pěkně přes čáru“;
          “you got this” → „to zvládneš“; “I'm not buying it” → „tomu nevěřím“.
        - “back off” → „couvej / dej mi pokoj / drž se dál“ by tone; “get out of
          here” → „vypadni / to snad ne“ by intent; “make it up to me” → „vynahradíš
          mi to“; “we're even” → „jsme si kvit“; “it's on me” → „zvu tě / jde to
          za mnou“; “I'm done” → „mám dost / končím“; “that's a wrap” → „je
          hotovo / tím končíme“.
        RUSSIAN → NATURAL CZECH
        - „да ладно“ → „ale no tak / fakt? / to snad ne“; „в смысле?“ →
          „jak to myslíš? / cože?“; „прикинь“ → „představ si / to si představ“;
          „не вопрос“ → „jasně / žádný problém“; „мне всё равно“ → „je mi to
          jedno“; „я не в курсе“ → „nemám tušení“; „отстань“ → „dej mi pokoj“;
          „не выдумывай“ → „nevymýšlej si“; „ты серьёзно?“ → „to myslíš vážně?“.
        - „жёстко“ → „drsný / hustý / tvrdě“; „попал“ → „jsem v průšvihu /
          zasáhl“; „отлетел“ → „dostal / odpadl / byl vyřazen“; „слился“ →
          „vycouval / vzdal to“; „затащил“ → „urval to / dotáhl tým k výhře“.
        UFC / MMA CZECH TERMS
        - “he's rocked” → „je otřesený / dostal tvrdý zásah“; “he's out cold” →
          „je v bezvědomí“; “he got clipped” → „schytal čistý zásah“; “he's
          hurt” → „je zraněný / něco ho bolí“; “he's down” → „je na zemi“;
          “he tapped” → „odklepal to / vzdal se“; “the referee stepped in” →
          „rozhodčí zasáhl“; “the corner threw in the towel” → „jeho roh hodil
          ručník do ringu“; “walk-off knockout” → „knockout a odchod vítěze“.
        - “take his back” → „dostat se mu za záda“; “he's defending the takedown”
          → „brání se stržení na zem“; “ground-and-pound” → „údery na zemi“;
          “he's fading” → „docházejí mu síly“; “he's got nothing left” →
          „už nemá z čeho brát“; “fight's over” → „je konec zápasu“.
        SCI-FI / ACTION / DRAMA / HORROR
        - “airlock” → „přechodová komora“; “life support” → „systém podpory
          života“; “hull breach” → „proražený trup“; “rogue AI” → „vzpurná AI“;
          “time loop” → „časová smyčka“; “parallel universe” → „paralelní vesmír“;
          “safe house” → „bezpečný úkryt“; “undercover” → „v utajení“;
          “double-cross” → „podrazit / zradit“; “stay with me” → „zůstaň se mnou“;
          “get down” → „k zemi / lehni si“ according to context.
        - “plot twist” → „dějový zvrat“; “backstory” → „minulost postavy“;
          “character arc” → „vývoj postavy“; “cliffhanger” → „napínavý konec“;
          “foreshadowing” → „náznak toho, co přijde“; “voice-over” → „komentář /
          voice-over“; “post-credits scene” → „potitulková scéna“.
        GAMES — SURVIVAL / HISTORICAL / MODERN / SCI-FI
        - “loot” → „loot / kořist / výbava“; “stash” → „zásoby / úkryt“;
          “crafting” → „výroba předmětů“; “durability” → „výdrž“; “bleed out”
          → „vykrvácet“; “safe zone” → „bezpečná zóna“; “extraction” →
          „evakuace / extrakce“; “respawn” → „znovuzrození / respawn“;
          “checkpoint” → „kontrolní bod“; “skill tree” → „strom dovedností“.
        - “siege” → „obléhání“; “keep” → „pevnost / hradní jádro“; “blacksmith”
          → „kovář“; “crossbow” → „kuše“; “ambush” → „přepadení / léčka“;
          “loadout” → „výbava“; “flanking” → „útok z boku“; “recon” →
          „průzkum“; “cyberware” → „kybernetické implantáty“; “skill cooldown”
          → „doba obnovení schopnosti“; “boss fight” → „souboj s bossem“.
    """.trimIndent()

    private val SLOVAK_GLOSSARY = """
        SLOVAK LIVE SPEECH AND DOMAIN PHRASEBOOK
        ENGLISH → NATURAL SLOVAK
        - “hold on” → „počkaj / vydrž“; “come on” → „no tak / ale prosím ťa /
          poď“; “cut it out” → „prestaň / nechaj to“; “give me a break” →
          „daj pokoj / to snáď nemyslíš vážne“; “I'm in” → „idem do toho“;
          “that's messed up” → „to je už cez čiaru“; “you got this” →
          „zvládneš to“; “I'm not buying it” → „tomu neverím“.
        RUSSIAN / CZECH → NATURAL SLOVAK
        - „да ладно“ → „ale no tak / naozaj? / to snáď nie“; „в смысле?“ →
          „ako to myslíš? / čože?“; „не вопрос“ → „jasné / žiadny problém“;
          „отстань“ → „daj mi pokoj“; „не выдумывай“ → „nevymýšľaj si“;
          „жёстко“ → „drsné / poriadne tvrdo“; Czech „to je mazec“ →
          „to je sila“; „dej mi pokoj“ → „daj mi pokoj“; „to zvládneš“ →
          „zvládneš to“.
        SPORT / MMA
        - “he's rocked” → „je otrasený / dostal tvrdý úder“; “he's out cold” →
          „je v bezvedomí“; “he tapped” → „odklepal to / vzdal sa“; “take him
          down” → „dostať ho na zem“; “the referee stepped in” → „rozhodca
          zasiahol“; “fight's over” → „zápas sa skončil“; “walk-off knockout”
          → „knockout a víťaz odchádza“.
        FILM / SCI-FI / GAMES
        - “plot twist” → „dejový zvrat“; “backstory” → „minulosť postavy“;
          “cliffhanger” → „napínavý koniec“; “airlock” → „prechodová komora“;
          “life support” → „systém podpory života“; “rogue AI” → „vzpurná AI“;
          “time loop” → „časová slučka“; “loot” → „korisť / výbava“;
          “crafting” → „výroba predmetov“; “safe zone” → „bezpečná zóna“;
          “quest” → „úloha / misia“; “checkpoint” → „kontrolný bod“;
          “boss fight” → „súboj s bossom“; “respawn” → „respawn / znovuzrodenie“.
        Use correct Slovak forms and vocabulary; do not fall back to Czech simply
        because a Czech phrase is shorter or looks familiar.
    """.trimIndent()

    private val RUSSIAN_GLOSSARY = """
        RUSSIAN LIVE SPEECH AND DOMAIN PHRASEBOOK
        CZECH / ENGLISH → NATURAL RUSSIAN
        - “come on” / „no tak“ → „ну давай / да брось / ну же“ by intent;
          “hold on” / „počkej“ → „подожди / погоди“; “give me a break” /
          „dej pokoj“ → „да отстань / ну хватит“; “I'm in” / „jdu do toho“ →
          „я в деле / я согласен / погнали“; “that's messed up” / „to je přes
          čáru“ → „это уже слишком“; “you got this” / „to zvládneš“ →
          „ты справишься“; “I'm not buying it” / „tomu nevěřím“ →
          „я в это не верю“.
        - „to je mazec“ / “that's wild” → „вот это жесть / ничего себе“;
          „mám toho dost“ / “I've had enough” → „с меня хватит“;
          „nech mě být“ / “leave me alone” → „оставь меня в покое“;
          „to myslíš vážně?“ → „ты серьёзно?“; „to beru“ → „идёт / договорились“.
        MMA / SPORT
        - “he's rocked” → „его потрясло / он потрясён после удара“; “he's out
          cold” → „он без сознания“; “he got clipped” → „он пропустил чистый
          удар“; “he tapped” → „он постучал / сдался“; “take his back” →
          „зайти за спину“; “ground-and-pound” → „добивание ударами в партере“;
          “referee stoppage” → „остановка боя судьёй“; “walk-off knockout” →
          „нокаут, после которого победитель спокойно уходит“.
        FILM / SCI-FI
        - “plot twist” → „неожиданный поворот сюжета“; “backstory” →
          „предыстория персонажа“; “cliffhanger” → „напряжённый финал“;
          “airlock” → „шлюзовая камера“; “life support” → „система
          жизнеобеспечения“; “hull breach” → „пробоина корпуса“;
          “rogue AI” → „вышедший из-под контроля ИИ“; “time loop” →
          „временная петля“; “parallel universe” → „параллельная вселенная“.
        GAMES
        - “loot” → „лут / добыча“; “loadout” → „комплект снаряжения“;
          “crafting” → „создание предметов“; “safe zone” → „безопасная зона“;
          “extraction” → „эвакуация / точка эвакуации“; “respawn” →
          „возрождение“; “checkpoint” → „контрольная точка“; “boss fight” →
          „битва с боссом“; “skill tree” → „дерево навыков“; “cooldown” →
          „перезарядка способности“; „катка“ → „матч / катка“; „затащить“ →
          „вытащить матч / принести команде победу“.
    """.trimIndent()

    private val ENGLISH_GLOSSARY = """
        ENGLISH LIVE SPEECH AND DOMAIN PHRASEBOOK
        CZECH / RUSSIAN → NATURAL ENGLISH
        - „dej pokoj“ / „отстань“ → “leave me alone / give me a rest”;
          „to myslíš vážně?“ / „ты серьёзно?“ → “are you serious?”;
          „to je mazec“ / „вот это жесть“ → “that's wild / that's intense”;
          „jdu do toho“ / „я в деле“ → “I'm in / I'm up for it”;
          „to zvládneš“ / „ты справишься“ → “you got this / you'll manage”;
          „mám toho dost“ / „с меня хватит“ → “I've had enough”;
          „neřeš to“ / „не парься“ → “don't worry about it / don't sweat it”.
        - „to je přes čáru“ / „это уже слишком“ → “that's out of line”;
          „jsme si kvit“ / „мы в расчёте“ → “we're even”;
          „vypadni“ / „сваливай“ → “get out / take off / beat it” by intensity;
          „nevymýšlej si“ / „не выдумывай“ → “don't make things up”;
          „to beru“ / „договорились“ → “deal / fair enough”.
        MMA / SPORT
        - „je otřesený“ / „его потрясло“ → “he's rocked”;
          „je v bezvědomí“ / „он без сознания“ → “he's out cold”;
          „odklepal to“ / „он сдался“ → “he tapped / he submitted”;
          „dostal tvrdý zásah“ / „пропустил чистый удар“ → “he got clipped”;
          „rozhodčí ukončil zápas“ / „судья остановил бой“ → “the referee
          stopped the fight”; „údery na zemi“ → “ground-and-pound”.
        FILM / SCI-FI
        - „dějový zvrat“ / „поворот сюжета“ → “plot twist”; „minulost postavy“ /
          „предыстория персонажа“ → “character backstory”; „časová smyčka“ /
          „временная петля“ → “time loop”; „paralelní vesmír“ /
          „параллельная вселенная“ → “parallel universe”; „přechodová komora“ /
          „шлюзовая камера“ → “airlock”; „systém podpory života“ /
          „система жизнеобеспечения“ → “life-support system”.
        GAMES
        - „výbava“ / „снаряжение“ → “loadout”; „kořist / loot“ / „лут“ →
          “loot”; „výroba předmětů“ / „создание предметов“ → “crafting”;
          „kontrolní bod“ / „контрольная точка“ → “checkpoint”; „souboj s bossem“ /
          „битва с боссом“ → “boss fight”; „bezpečná zóna“ / „безопасная зона“ →
          “safe zone”; „doba obnovení schopnosti“ / „перезарядка способности“ →
          “cooldown”.
    """.trimIndent()
}
