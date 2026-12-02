# Multi-Agent Travel Planner

A JADE multi-agent system that plans a round trip between European cities. Provider agents compete with offers, a Recommendation agent ranks the plans, and the Planner books the best one. Price negotiation is the next step (not implemented yet).

Group: Kacper Neumann, Bartłomiej Śliwa, Stanisław Apanasiewicz

## Requirements

- **Java 17 or newer.** Check with `java -version`.
- **Maven 3.8 or newer.** Check with `mvn -v`. If the command is not recognized, see [Installing Maven](#installing-maven).
- **IntelliJ idea would be the best tool**



JADE is downloaded automatically by Maven from Maven Central (`de.enflexit.jade`, a build of the original JADE 4.6 code).

## Build and run


1. run this in terminal
 `$env:Path += ";C:\Program Files\JetBrains\IntelliJ IDEA 2025.2\plugins\maven\lib\maven3\bin"` (or change IDEA 202X.X to what you have)
Run these from the project folder (the one containing `pom.xml`):

```bash
# compile and run directly
mvn compile exec:java

# or build a runnable jar (JADE is bundled inside) and run it
mvn package
java -jar target/travel-planner.jar

# run with a different config file
java -jar target/travel-planner.jar path/to/my-config.properties
```

The first build downloads JADE and the Maven plugins, so it takes a minute.

Expected output: after the JADE startup log the console menu appears. Choose `3` and then `1` to send the first sample request; the providers' offers, the selected round trip and the ranking of the best plans follow:

```
  [R0001] Planner agreed: sent CFP to 3 transport providers (outbound and return) and 3 accommodation providers
[transport1] PROPOSE R0001: 72.84 EUR TRAIN DanubeExpress Krakow-Warsaw 05:05-07:53 2h 48min 0 changes
...
Selected plan:
  outbound  TRAIN DanubeExpress Krakow-Warsaw 05:05-07:53 2h 48min 0 changes    72.84 EUR  (transport1)
  return    AIR AtlanticDemo Warsaw-Krakow 09:18-11:16 1h 58min 0 changes   123.86 EUR  (transport2)
  stay      Hotel Canal Stay 615, Warsaw, 4*, rating 8.6, 4.8 km from centre, breakfast, 5 night(s) x 41.58 EUR   207.90 EUR  (hotel1)
  Total: 404.60 EUR

Ranking of 6 plan(s) for priority BALANCED (weights: price 0.33, time 0.33, comfort 0.33; budget 1483.99 EUR):
1. score 0.66  (price 0.73, time 0.45, comfort 0.79)  total 404.60 EUR
   outbound transport1 72.84 EUR, return transport2 123.86 EUR, stay hotel1 207.90 EUR
...
```

Stop it with `Ctrl+C`. Set `jade.gui=true` in `config.properties` to open the JADE management GUI (useful for the Sniffer and for viewing the DF).

## Running in IntelliJ IDEA (no Maven install needed)

IntelliJ comes with its own Maven, so you can work in it without installing Maven separately.

1. `File → Open` → choose the project folder. IntelliJ imports it as a Maven project. If it asks, click **Load Maven project**.
2. Open `src/main/java/travelplanner/Launcher.java` and click the green arrow next to `main`.

To run a Maven command, open the **Maven** tool window on the right, click **Execute Maven Goal** (the `m` icon), and type, for example, `mvn compile exec:java`.

If a Java version error appears, set `File → Project Structure → Project → SDK` to 17 or newer.

Note: IntelliJ's built-in Maven is **not** available in a terminal. To use `mvn` in PowerShell or cmd, install Maven as described below.

## Installing Maven

### Windows

1. **Check Java.** In PowerShell, `java -version` should show 17 or higher.
2. **Download Maven.** Get the *Binary zip archive* (`apache-maven-3.9.x-bin.zip`) from https://maven.apache.org/download.cgi.
3. **Extract it** to a permanent location, for example `C:\tools\apache-maven-3.9.11`. Make sure the zip isn't extracted into a doubled folder like `apache-maven-3.9.11\apache-maven-3.9.11`: the `bin` folder should be directly inside.
4. **Add Maven to PATH:**
    1. Press Start, type **environment variables**, and open **Edit environment variables for your account**.
    2. Select **Path** → **Edit** → **New**, and enter the `bin` folder, e.g. `C:\tools\apache-maven-3.9.11\bin`.
    3. Click OK on all windows.
5. **Set JAVA_HOME** (if not already set). In the same window, click **New** under user variables, name it `JAVA_HOME`, and set it to your JDK folder, e.g. `C:\Program Files\Java\jdk-17`. Use the JDK folder itself, not its `bin` subfolder. In IntelliJ, the JDK path is shown under `File → Project Structure → SDKs`.
6. **Open a new terminal.** Already-open windows, including IntelliJ's terminal until IntelliJ restarts, don't see the change.
7. **Verify:** `mvn -v` should print the Maven version and the Java version it uses.

Instead of steps 2–4, you can use a package manager: `choco install maven` (Chocolatey) or `scoop install maven` (Scoop).

**Troubleshooting**

- Check whether the terminal sees Maven on its PATH:
  ```powershell
  $env:Path -split ';' | Select-String -Pattern 'maven'
  ```
  No output means the PATH entry is missing or the terminal was opened before it was added.
- If you need `mvn` right away in one terminal, you can borrow IntelliJ's built-in Maven for that session. Adjust the IntelliJ version to match yours:
  ```powershell
  $env:Path += ";C:\Program Files\JetBrains\IntelliJ IDEA 2025.2\plugins\maven\lib\maven3\bin"
  ```

### macOS

```bash
brew install maven
mvn -v
```

### Linux (Debian/Ubuntu)

```bash
sudo apt update
sudo apt install maven
mvn -v
```

## Project layout

```
pom.xml                          build config, JADE dependency
src/main/java/travelplanner/
    Launcher.java                starts the JADE platform and the agents from config
    agents/                      one class per agent type
    model/                       trip request, offers and message formats
    recommendation/              plan scoring (plain Java, no JADE)
    ui/                          console menu
src/main/resources/
    config.properties            platform settings, agent list, user settings
    data/                        transport, accommodation and sample request CSVs
```

See `ProjectFiles.md` for a description of each file.

## Adding an agent

1. Create the class in `src/main/java/travelplanner/agents/` with `package travelplanner.agents;`, extending `jade.core.Agent`.
2. Add it to `agents=` in `config.properties`, before `user`:

   ```
   agents=transport1:travelplanner.agents.TransportAgent(AlpineRail,DanubeExpress);\
          hotel1:travelplanner.agents.AccommodationAgent(hotel);\
          recommender:travelplanner.agents.RecommendationAgent;\
          planner:travelplanner.agents.PlannerAgent;\
          user:travelplanner.agents.UserAgent
   ```

   Each agent receives the whole config as `getArguments()[0]`. Values in parentheses follow as `getArguments()[1]`, `[2]`, …

## Other problems

**`Port 1099 already in use`.** Another JADE platform is still running. Stop it, or change `jade.port` in `config.properties`.

**`ClassNotFoundException` for an agent.** The class name in `agents=` must match the class's package and name exactly, e.g. `travelplanner.agents.PlannerAgent`.