# TOMBS SMP
Paper 1.21.4 / Java 21

A YouTube-SMP style magic-book plugin built around seven completely different Tomb powers.

## BOOKS
- Blood — Blood Chain / Blood Bank
- Gale — Windstep / Momentum
- Void — Void Pocket / Consume
- Snow — Frost Daggers / Whiteout
- Ember — Ignite / Overheat
- Soul — Soul Beam / Soul Silence + passive Soul Sense
- Nature — Thornfangs / Garden of Wrath

## CONTROLS
Right Click = AB1
Sneak + Right Click = AB2
Soul Sense = passive while holding Soul
/tombs book = open the book GUI

## STARTING BOOK
The first time a player joins, if they do not already have a Tomb Book, they receive one random book.

## BOOK DEATH / STEALING
A player's Tomb Book drops when they die.
The book can be picked up by another player.
The death message announces which book was lost.

## TOMBS
`/tombs tomb` generates a small stone/deepslate tomb at your location.
The tomb includes a loot chest containing a random Tomb Book and a Tomb Guardian.

## EVENT CENTER
Stand where you want the event to happen and run:
`/tombs setcenter`

## REROLL EVENT
Run:
`/tombs event start`

The event:
1. Pulls every online player to the saved Event Center.
2. Starts a 5-second countdown.
3. Plays the deep-dark event sound sequence.
4. Flashes everyone at the same moment.
5. Removes their old Tomb Book.
6. Gives everyone a new random Tomb Book.
7. Randomly teleports everyone 350-650 blocks from the Event Center.
8. Announces that the Tombs have chosen again.

## ADMIN COMMANDS
/tombs give <book> [player]
/tombs book
/tombs setcenter
/tombs event start
/tombs tomb
/tombs reload
/tombs info

## BALANCE
Ability damage is deliberately low.
The plugin caps ability raw damage at 4 before normal armor calculations.
Soul Beam is 3 raw damage.
Frost Daggers are 2 raw damage each.
Nature Thornfangs are 1.5 raw damage each.
Ember's stack burst and Overheat are capped as well.
Blood Bank makes max health 5 hearts for 5 seconds and gives Strength III.

## BUILD
Use Gradle with Java 21.
The build creates `TombsSMP-1.1.0.jar`.

The server should be Paper 1.21.4.

## Apple of God
Crafting recipe: 1 Nether Star + 1 Enchanted Golden Apple (shapeless).
Right-click the Apple of God while holding it to consume one apple and reroll your soul-bound Tomb Book once.
The new book is chosen randomly from Blood, Gale, Void, Snow, Ember, Soul, and Nature.
Tomb Books are soul-bound and survive death; they never drop as loot.
