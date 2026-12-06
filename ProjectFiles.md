# Project files overview

What each file in the project does, and how crucial it is.

**Rating scale**
- **10**: the project doesn't build or start without it
- **7–9**: core to how the system works or to the course requirements
- **4–6**: useful or needed for now, but small or easy to replace
- **1–3**: convenience only

## Summary

| File | Role | Rating |
|---|---|:---:|
| `pom.xml` | Build config, JADE dependency | **10** |
| `Launcher.java` | Starts JADE and all agents | **10** |
| `model/TripRequest.java` | The trip request data + validation | **9** |
| `config.properties` | Platform settings and agent list | **9** |
| `agents/PlannerAgent.java` | Coordinates round-trip CFPs, recommendation, booking | **9** |
| `agents/PlanNegotiationBehaviour.java` | Buyer side: negotiate the ranked plans, commit, rollback, fallback | **9** |
| `agents/PartNegotiationBehaviour.java` | Buyer side: alternating offers for one part with one seller | **8** |
| `negotiation/*.java` | Concession formula, buyer and seller strategies, message format | **8** |
| `agents/MessageLog.java` | Prints every ACL message sent (message trace) | **7** |
| `agents/ProviderAgent.java` | Shared seller side: DF, PROPOSE/REFUSE, negotiation, INFORM/FAILURE | **9** |
| `agents/TransportAgent.java` | Offers connections from the transport data | **8** |
| `agents/AccommodationAgent.java` | Offers stays from the accommodation data | **8** |
| `agents/UserAgent.java` | Represents the traveller | **8** |
| `model/TripRequestCsv.java` | CSV message format | **8** |
| `model/MessageFields.java` | key=value message format (offers, choices) | **8** |
| `model/TripPart.java` | The three parts of a round trip | **7** |
| `model/Priority.java` | Allowed `priority` values | **6** |
| `model/TransportOption.java` | One row of the transport data | **7** |
| `model/AccommodationOffer.java` | One row of the accommodation data | **7** |
| `model/ProviderCsv.java` | Loads the provider datasets | **7** |
| `data/europe_travel_transport.csv`, `data/europe_travel_accommodation.csv` | Provider datasets | **8** |
| `data/europe_travel_user_requests_500.csv` | Sample trip requests | **3** |
| `README.md` | Build/run instructions (required for release) | **7** |
| `ui/ConsoleUserInterface.java` | Command-line menu | **7** |
| `agents/RecommendationAgent.java` | Ranks round-trip plans by the user's priority | **9** |
| `recommendation/*.java` | Plan scoring: weights, plans, scorer | **9** |
| `model/TransportMode.java` | Allowed `preferred_mode` values | **6** |
| `ui/UserInterface.java` | Contract between agent and UI | **5** |
| `agents/DummyProviderAgent.java` | Fixed-offer test provider (not in the default config) | **2** |
| `.gitignore` | Keeps build output out of Git | **3** |

All Java paths are under `src/main/java/travelplanner/`; resources are under `src/main/resources/`.

---

## Build and startup

### `pom.xml`: 10/10
Maven's project file. It sets Java 17, downloads JADE (`de.enflexit.jade` from Maven Central), and configures:
- `mvn compile exec:java`, which runs the program directly
- `mvn package`, which builds the runnable `target/travel-planner.jar`

**Why 10:** without it there's no build, no JADE and no way to run the project.

### `Launcher.java`: 10/10
The program's `main` method. It reads `config.properties`, turns the message trace on or off (`MessageLog.configure`), starts the JADE main container (with the AMS and DF), then creates every agent listed in `agents=`, in that order. Each agent receives the whole config as its first argument.

**Why 10:** nothing starts without it.

### `src/main/resources/config.properties`: 9/10
All settings in one place:
- JADE host, port, and whether to open the JADE GUI
- `log.messages`: print every ACL message the agents send (default `true`)
- `agents=`: which agents start, with which class and arguments. Providers come first and the User comes last.
- `user.*`: User agent settings (UI type, planner name, reply timeout, shutdown on quit)

**Why 9:** the Launcher fails without it. It's also the place to switch between dummy and real agents without touching code.

---

## Agents (`agents/`)

### `PlannerAgent.java`: 9/10
The coordinator and buyer. Each trip request (keyed by `request_id`) is a round trip of three parts: outbound trip, return trip and stay. Each part has its own conversation-id, `request_id/part` (e.g. `R0001/out`, `R0001/ret`, `R0001/stay`). For each request it:
1. parses the CSV request and replies AGREE to the user
2. searches the DF for `transport` and `accommodation` providers and sends the CFPs: the trip to the transport providers (outbound), the trip with origin and destination swapped to the transport providers (return), and the trip to the accommodation providers (stay)
3. collects PROPOSE/REFUSE answers; if a part got no offer at all, it rejects the offers it has and replies FAILURE to the user, naming the missing part(s)
4. sends the trip request and the proposals to the Recommendation agent
5. starts a `PlanNegotiationBehaviour` with the Recommender's ranked plans (see below)
6. when it ends, sends the booked plan (asked and agreed price per part, savings, score) or the reason for the failure, with the Recommender's ranking, to the user

A message it can't read fails only its own request (FAILURE to the user); the other requests go on. Its main loop takes every message except the negotiation ones (`protocol=travel-negotiation`), which belong to the negotiation behaviours.

**Why 9:** it's the centre of the system and covers DF discovery and the CFP protocol (checkpoint 2). Still missing: timeouts while collecting the CFP answers.

### `PlanNegotiationBehaviour.java`: 9/10
The Planner's buyer side for one request, after the ranking (Stage 1: commit only when the outbound trip, the return trip and the stay all agreed on a price; if a part fails, release the others and try the next plan). For each ranked plan, best first:
1. **Parallel negotiation:** the parts without a deal yet are negotiated at the same time, one `PartNegotiationBehaviour` each inside a `ParallelBehaviour` (WHEN_ALL)
2. **Commit:** when all three agreed, ACCEPT_PROPOSAL with the agreed price to each seller, then wait for INFORM (booked) or FAILURE
3. **Rollback:** if a booking fails, CANCEL to the parts already booked (Cancel meta-protocol)
4. **Fallback:** the failed part (that seller for that part) is ruled out and the next plan is tried; plans using it are skipped. Deals already reached are reused, not negotiated again.

At the end, every offer that wasn't booked is released with REJECT_PROPOSAL. Answers are awaited with a 5 s timeout.

**Why 9:** it is the negotiation step of the final demo (negotiate → agree → final plan with the negotiation outcome).

### `PartNegotiationBehaviour.java`: 8/10
Alternating offers with one seller for one part: the Planner sends PROPOSE `price=...;round=...`; the seller answers ACCEPT_PROPOSAL (deal at the buyer's offer; an answer with another price fails the part), REJECT_PROPOSAL with its counter-offer, or REFUSE (it withdraws). `BuyerStrategy` decides whether to accept the counter (by proposing exactly that price), counter again or withdraw. A generic `Behaviour` with a step state machine; it waits with `block(ms)` and receives only its own replies (same protocol, conversation-id and sender). Not negotiated when the request has `negotiation_enabled=no` or the stay offer has `negotiable=no`: the asked price is the deal.

**Why 8:** the bilateral negotiation itself.

### `MessageLog.java`: 7/10
The message trace. Every agent sends through `MessageLog.send(agent, msg)` instead of `send(msg)` (`Agent.send` is final in JADE, so it can't be overridden). Before sending it prints one line: conversation-id, sender -> receiver(s), performative and a short summary of the content (trip, price and round, ranked plans, or the first line of text). Switched off with `log.messages=false`. JADE's own DF requests don't go through it, so the Planner prints the DF search result itself.

**Why 7:** shows the whole conversation between the agents in the console, not only the final result. The JADE Sniffer shows the same as a diagram.

### `negotiation/` (`Concession`, `ConcessionStrategy`, `BuyerStrategy`, `SellerStrategy`, `Move`, `RankedPlan`, `NegotiationProtocol`): 8/10
Plain Java without JADE, so it can be tested on its own:
- `Concession`: `p(t) = p0 + (pr - p0) * (t/T)^beta`, never beyond the reservation value pr
- `ConcessionStrategy`: Boulware (beta 3), linear (1), Conceder (1/3); the buyer's comes from the priority: `LOW_COST` Boulware, `FAST`/`COMFORT` Conceder, `BALANCED` linear
- `BuyerStrategy`: opening offer 80% of the asked price; reservation value min(asked price, the user's limit for that part + 15%), never sent; deadline 5 rounds; accept a counter that is no higher than its next offer
- `SellerStrategy`: placeholder linear seller from the asked price down to a hidden minimum in 6 rounds, withdraws after that
- `Move`: accept, counter or withdraw
- `RankedPlan`: one line of the Recommender's ranking (`rank=1;out=...;ret=...;stay=...;score=0.66`)
- `NegotiationProtocol`: the protocol name and the `price`/`round` content

**Why 8:** the negotiation algorithm, required by the course.

### `UserAgent.java`: 8/10
Represents the traveller. It gets requests from the UI, sends each to the Planner as a REQUEST with CSV content, and shows the replies: AGREE as progress, INFORM as the result, REFUSE/FAILURE/NOT_UNDERSTOOD as errors. On quit, it shuts down the platform.

**Why 8:** it's the entry point for every request and one of the required agent roles.

### `RecommendationAgent.java`: 9/10
Registers in the DF as `recommendation`. It receives the trip request and all proposals from the Planner (one per line: `agent=...;part=...;` plus the provider's PROPOSE fields), combines them into every possible round trip (outbound x return x stay) and ranks them with `PlanScorer`. It replies INFORM with one line per ranked plan, best first, e.g. `rank=1;out=transport1;ret=transport2;stay=hotel1;score=0.66` (the Planner negotiates them in this order), followed by the top 3 plans with their score breakdown, which the Planner shows to the user. FAILURE when a part has no offer or the request can't be read.

**Why 9:** the recommendation algorithm is one of the course's required algorithms.

### `recommendation/` (`Weights`, `LegOffer`, `StayOffer`, `Plan`, `ScoredPlan`, `PlanScorer`): 9/10
The scoring, in plain Java without JADE so it can be tested on its own:

`Score = w_price * PriceScore + w_time * TimeScore + w_comfort * ComfortScore`

- weights from the priority: the chosen criterion 0.6, the other two 0.2 (BALANCED: 1/3 each)
- PriceScore = 1 - total price / budget, budget = 2 x `max_transport_eur` + nights x `max_hotel_per_night_eur`
- TimeScore = 1 - travel minutes / (2 x `max_transport_duration_min`)
- ComfortScore = 0.6 x stay (rating, stars, distance, breakfast) + 0.4 x legs (comfort score, changes)

Every part is 0–1 and measured against the user's own limits or fixed scales, not against the other plans, so a small price difference stays a small score difference.

**Why 9:** it is the recommendation algorithm.

### `ProviderAgent.java`: 9/10
Abstract base of the Transport and Accommodation agents. It registers in the DF under `transport` or `accommodation` and runs the seller side of the protocol. It keeps one open offer per conversation-id, so a transport provider can hold an outbound and a return offer for the same request:
- CFP with the trip request CSV: PROPOSE with the offer's fields when something matches, otherwise REFUSE with the reason (also when the CFP can't be read, so the Planner's answer count always adds up)
- PROPOSE from the Planner (negotiation, `price` and `round`): ACCEPT_PROPOSAL, REJECT_PROPOSAL with a counter-offer, or REFUSE when it withdraws, decided by `SellerStrategy`
- ACCEPT_PROPOSAL (with the agreed `price`): INFORM `Booking confirmed: ...`, or FAILURE when no offer is open or the price wasn't agreed
- CANCEL: undoes the booking and answers INFORM; the offer stays open
- REJECT_PROPOSAL: drops the open offer, no reply

Each offer has a hidden minimum price (never sent): stays drop by up to `max_discount_percent` when `negotiation_enabled` is yes, transport by up to 10% (the data has no discount column).

PROPOSE content is `key=value` pairs (see `MessageFields`): `type`, `price` (total EUR), the facts of the offer, and `desc` (one-line text) last, e.g.
`type=transport;price=72.84;offerId=T0402;mode=TRAIN;provider=DanubeExpress;from=Krakow;to=Warsaw;departure=05:05;arrival=07:53;durationMin=168;transfers=0;comfort=4.4;refundable=no;desc=...`

The config values in parentheses are filters (operators or property types); none means the whole dataset.

**Why 9:** all six providers run on it. The seller negotiation is a simple linear placeholder; the Boulware and Conceder seller strategies are still to be added (a different beta in `Concession`).

### `TransportAgent.java`: 8/10
Loads `europe_travel_transport.csv`, keeps the connections of its operators, and proposes the cheapest one for the requested leg (origin to destination; for the return trip the Planner sends the request with the two swapped) that fits the preferred mode, `max_transport_duration_min` and `max_transport_eur`. The config runs three instances: rail operators, airline operators, and a mixed group.

**Why 8:** one of the required agent roles.

### `AccommodationAgent.java`: 8/10
Loads `europe_travel_accommodation.csv`, keeps the property types it was given, and proposes the cheapest stay in the destination that meets `min_hotel_rating`, `max_center_distance_km` and `max_hotel_per_night_eur`. The price is the total for all nights. The config runs three instances: hotels, hostels and guesthouses, apartments.

**Why 8:** one of the required agent roles.

### `DummyProviderAgent.java`: 2/10
Fixed-offer Transport/Accommodation agent: always proposes the price and description given in the config, plus fixed values for the fields the Recommender scores (duration, changes, comfort / stars, rating, distance, breakfast). It never lowers its price in a negotiation. It confirms bookings, or, with a 4th argument `failBooking`, answers FAILURE, which shows the Planner's rollback and fallback, e.g.
`hotel4:travelplanner.agents.DummyProviderAgent(accommodation,50,Test hotel,failBooking)`.
No longer in the default config; kept for quick tests.

**Why 2:** replaced by `TransportAgent` and `AccommodationAgent`; only for tests.

---

## Data model (`model/`)

### `TripRequest.java`: 9/10
One trip request with all 12 fields (origin, destination, budgets, nights, mode, max duration in minutes, rating, distance, negotiation, priority). The constructor checks every value, so an invalid request can't exist. `describe()` gives a readable summary, and `returnLeg()` gives the same request with origin and destination swapped, for the return trip.

**Why 9:** every agent that handles a request uses it. Without it, nothing compiles.

### `TripRequestCsv.java`: 8/10
Converts a `TripRequest` to and from CSV:
- the message content (header + one row) the User sends and the Planner reads
- reading `europe_travel_user_requests_500.csv`
- field parsers for typed input (accepts `243,87` as well as `243.87`)

The last column, `priority`, is optional when reading: rows without it (like the sample file) or with an empty value get `BALANCED`. Rows are always written with it. In message content, the header and the row must have the same number of columns.

**Why 8:** it defines the message format between agents. Kept separate from `TripRequest` so the format can change (e.g. to JSON) without touching the data class. It could be merged into `TripRequest` if you prefer fewer files.

### `TransportMode.java`: 6/10
Enum of allowed `preferred_mode` values: `ANY`, `TRAIN`, `AIR` (the same names as the `mode` column in the transport data). It catches typos when a request is created.

**Why 6:** small, but `TripRequest` depends on it (the project doesn't compile without it). Update it if your transport data uses different names.

### `Priority.java`: 6/10
Enum of allowed `priority` values: `LOW_COST`, `FAST`, `COMFORT`, `BALANCED`. The Recommendation agent turns it into weights for price, travel time and comfort (see `Weights`). `BALANCED` is the default when a request doesn't say.

**Why 6:** small, but the recommendation algorithm depends on it.

### `TripPart.java`: 7/10
Enum of the three parts of a round trip: `OUTBOUND` (`out`), `RETURN` (`ret`), `STAY` (`stay`). The short keys are used in conversation-ids and in the Recommender's answer.

**Why 7:** the Planner and the Recommender use it to keep the three parts apart.

### `MessageFields.java`: 8/10
Reads and writes message content as `key=value` pairs separated by `;` (offers, the Recommender's choice). Fields are read by name, so new fields can be added without breaking the receivers. Also formats money and numbers with a dot.

**Why 8:** it defines the offer format shared by the providers, the Planner and the Recommender.

### `TransportOption.java`, `AccommodationOffer.java`: 7/10
One row of the transport and accommodation datasets, with every CSV column as a typed field. `fromCsvRow` parses a line, `describe()` gives the one-line text and `offerFields()` the facts sent in PROPOSE messages (duration, changes, comfort; stars, rating, distance, breakfast, ...). `AccommodationOffer` also keeps `negotiation_enabled` and `max_discount_percent`, which give the provider's hidden minimum price; `max_discount_percent` is not sent, because it is the provider's private limit.

**Why 7:** the providers' data representation.

### `ProviderCsv.java`: 7/10
Loads a dataset from the classpath (`/data/...`), checks its header and parses each line with the given row parser. Errors report the file and line number.

**Why 7:** without it the providers have no data.

---

## User interface (`ui/`)

### `ConsoleUserInterface.java`: 7/10
The command-line menu:
1. type a request field by field (the transport time is asked in **hours** and stored in minutes; Enter on priority means `BALANCED`)
2. paste a CSV line (the priority column may be left out)
3. send a sample request, or all of them

It runs on its own thread, so the agent can keep receiving messages, and it waits for each reply before showing the menu again.

**Why 7:** currently the only way to give the system input.

### `UserInterface.java`: 5/10
An interface listing what any UI must do: show status/result/error, and notify the agent on submit and quit. `UserAgent` only talks to this interface.

**Why 5:** not strictly needed today, but it's what makes adding a Swing GUI later a one-line change in `UserAgent`.

---

## Other files

### `README.md`: 7/10
Requirements, build and run commands, IntelliJ usage, Maven installation, project layout, how to add an agent, troubleshooting.

**Why 7:** not needed to run anything, but the final release **must** include build and run instructions the teacher can reproduce.

### `src/main/resources/data/europe_travel_transport.csv`, `europe_travel_accommodation.csv`: 8/10
The provider datasets: 1000 connections (train and air) and 1000 properties (hotels, hostels, guesthouses, apartments). The Transport and Accommodation agents load them at startup.

**Why 8:** without them the providers have nothing to offer.

### `src/main/resources/data/europe_travel_user_requests_500.csv`: 3/10
500 sample trip requests, used by menu option 3 (pick one by number, or send all).

**Why 3:** handy for testing and the demo. Nothing breaks without it, but menu option 3 then finds no samples.

### `.gitignore`: 3/10
Keeps `target/`, IntelliJ files and the files JADE writes on every run out of Git.

**Why 3:** not needed to run anything, but without it the repository gets cluttered with build output.

---

## Generated files (don't commit)

| File / folder | Created by | Notes |
|---|---|---|
| `target/` | Maven | Compiled classes and the jar; rebuilt every time |
| `APDescription.txt` | JADE, on every run | Platform description; safe to delete |
| `MTPs-Main-Container.txt` | JADE, on every run | Message transport addresses; safe to delete |
| `.idea/`, `*.iml` | IntelliJ | Local IDE settings |

All of these are already in `.gitignore`.