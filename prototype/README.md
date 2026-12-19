# Agents screen prototype

This standalone Android mock uses local Compose components, copies of the app’s theme and motion files, fake data and local callbacks. It has no bridge, network, credentials, push or live data. Production sources and dependencies are unchanged.

The scrolling list starts with the total and a quiet, static working count beneath it. Neither count opens an explanation. The labelled **Working only** switch filters rows without changing either count. The layout reserves a 16 dp trailing inset for the switch and moves the control below the counts when the groups no longer fit.

## Fixtures

Use the menu beside Light/Dark. Changing fixtures resets list position, filtering and disclosures.

| Fixture | What to inspect |
| --- | --- |
| Paired | Three agents, two working. Expand Build assistant’s status chevron for two task branches or Research’s for one. The host can fold when the filter is off. |
| Long text | The same roster with a long agent name and a long task title. Expand Build assistant to inspect the title. |
| No host | Zero agents, zero working, pairing guidance and a local Pair a host action. The switch is absent. |
| Zero working | Two agents, neither working. The filter starts on with “No agents working”. Show all agents turns it off and reveals both rows. |
| No match | A simulated search with no results. Show all agents changes “No working agents match your search” to “No sandbox or agent matches.” The simulated search remains in effect. |

Host details, sandbox, agent, task and pairing actions open local placeholders. There is no editable search or real pairing flow.

## Verification status

This correction is source-only. No build, render, capture or accessibility check was run. An earlier harness reported a successful build without independent verification. A separate proxy build refusal remains unresolved and was neither retried nor rerouted. Earlier captures predate these changes and their installed APK is unidentified. See [HANDOFF.md](HANDOFF.md) for provenance and remaining checks.
