# Scenarios E8 and E11: what each run measured

| Step | Design | Measured |
|---|---|---|
| E8 repeated check-in | BASELINE | once, 1.0 s after the start of the application began |
| E8 repeated check-in | HYBRID | once, 1.1 s after the start of the application began |
| E8 end of the final window | BASELINE | once, 1.0 s after the start of the application began |
| E8 end of the final window | HYBRID | once, 1.0 s after the start of the application began |
| E8 daily notice of the waiting period | HYBRID | once, 0.7 s after the start of the application began |
| E8 end of the waiting period | HYBRID | once, 0.7 s after the start of the application began |
| E8 down for 8 days from the start of the waiting period | HYBRID | notices at day 10 + 1:00 and day 18 + 1:00, then every day; the owner who cancelled 3 days after the restart: no release; the owner who stayed away: released at day 25 + 1:00 |
| E8 down from the final check-in for 5 hours | BASELINE | the old button still accepted at day 10 + 23:59; the final check-in again at day 11; the owner who stayed away: RELEASED at day 11 + 1:00 |
| E8 down from the final check-in for 5 hours | HYBRID | the old button still accepted at day 10 + 23:59; the final check-in again at day 11; the owner who stayed away: AWAITING_CONFIRMATION at day 11 + 1:00 |
| E11 | HYBRID | old deadline day 17 + 1:00 passed without a release, across a restart; recovery notice at day 20 + 2:00, new deadline day 27 + 2:00; the owner who cancelled: no release; the owner who stayed away: released at day 27 + 2:00 |
