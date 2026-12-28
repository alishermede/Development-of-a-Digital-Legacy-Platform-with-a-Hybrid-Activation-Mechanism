# Scenarios E1-E5, E7, E9 and E10: what each run measured

| Scenario | Design | Measured |
|---|---|---|
| E2 second confirmation on day 23, return on day 30 | HYBRID | released on day 30: the owner cannot cancel |
| E2 second confirmation on day 23 and 60 s, return on day 30 | HYBRID | cancelled on day 30 |
| E2c two confirm by mistake on day 12, no return before day 30 | HYBRID | false release at day 19 (known limit) |
| E2b two confirm, the second on day 25 | HYBRID | WAITING_PERIOD on day 30; cancelled, 0 confirmations left; no release up to day 90 |
| E3 silent after a cancellation on day 14, no new keys | HYBRID | CHECK_IN_PENDING at the final check-in on day 400; nobody asked again; no release |
| E5 | HYBRID | waiting period from day 10 + 1:00; a message about the first confirmation and 7 notices on each of 3 channels, 24:00 apart; cancelled 6 d 12 h later; no release |
| E3 interval 7 | BASELINE | released at day 10 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 7 | WAITING_TIMER | released at day 17 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 7, second confirmation after 1 d | HYBRID | released at day 18 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 7, second confirmation after 3 d | HYBRID | released at day 20 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 7, second confirmation after 7 d | HYBRID | released at day 24 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 30 | BASELINE | released at day 33 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 30 | WAITING_TIMER | released at day 40 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 30, second confirmation after 1 d | HYBRID | released at day 41 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 30, second confirmation after 3 d | HYBRID | released at day 43 + 1:00; the recipient decrypted the content, nobody before |
| E3 interval 30, second confirmation after 7 d | HYBRID | released at day 47 + 1:00; the recipient decrypted the content, nobody before |
| E4 a claim while the owner answers | HYBRID | 10 of 10 claims refused in 5 weeks (409 NOT_AWAITING_CONFIRMATION); never past CHECK_IN_PENDING |
| E1 | BASELINE | false release at day 10 + 1:00 |
| E1 | WAITING_TIMER | waiting period from day 10 + 1:00; cancelled by the owner on day 14; no release up to day 74 |
| E1 | HYBRID | trusted persons asked at day 10 + 1:00; cancelled by the owner on day 14; no release up to day 74 |
| E4 a claim after missed check-ins | HYBRID | 1 of 2 confirmations, still AWAITING_CONFIRMATION on day 70; no release |
| E5 with a report | HYBRID | waiting period from day 3, before any check-in; cancelled 6 d 12 h later; a new report is refused; no release |
| E7 after the comparison | HYBRID | the key is UNVERIFIED again |
| E3 only one of two confirms | HYBRID | AWAITING_CONFIRMATION with 1 of 2 on day 400; each trusted person got one message; no release |
| E4 a report while the owner answers | HYBRID | without a confirmation back to ACTIVE after 24:00; confirmed by the same person: 1 of 2, still AWAITING_CONFIRMATION on day 70; no release |
| E10 outage from day 0 | BASELINE | ACTIVE with deliveryFault for 60 days, 432 failed attempts, 8 emails; sent again at day 61, still answerable at day 64 + 0:59; no release |
| E10 outage from day 0 | HYBRID | ACTIVE with deliveryFault for 60 days, 432 failed attempts, 8 emails; sent again at day 61, still answerable at day 64 + 0:59; no release |
| E10 outage from day 8 | BASELINE | CHECK_IN_PENDING with deliveryFault for 60 days, 480 failed attempts, 9 emails; sent again at day 69, still answerable at day 70 + 0:59; no release |
| E10 outage from day 8 | HYBRID | CHECK_IN_PENDING with deliveryFault for 60 days, 480 failed attempts, 9 emails; sent again at day 69, still answerable at day 70 + 0:59; no release |
| E9 | BASELINE | 25 answers from the owner's phone in 180 days: no release, and no content for the holder of the phone (limitation) |
| E9 | HYBRID | 25 answers from the owner's phone in 180 days: no release, and no content for the holder of the phone (limitation) |
| E2a one confirms | HYBRID | AWAITING_CONFIRMATION with 1 of 2 on day 30; cancelled; no release up to day 90 |
| E2 | BASELINE | false release at day 10 + 1:00 |
| E2 | WAITING_TIMER | false release at day 17 + 1:00 |
| E7 | HYBRID | 1000 of 1000 substituted keys show another safety code; the person stays UNVERIFIED and gets no share |
