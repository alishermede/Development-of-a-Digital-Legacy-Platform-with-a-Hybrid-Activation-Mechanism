----------------------------- MODULE Activation -----------------------------
(***************************************************************************)
(* The activation process of one owner, as the backend implements it       *)
(* (src/backend/src/main/java/kz/dlp/activation).  Every action names the  *)
(* Java method it stands for.  README.md lists what is left out and why.   *)
(*                                                                         *)
(* Time is discrete.  One day is Day units, so the default steps of        *)
(* FR-ACT-03 (+2 days, +1 day, one short final window) keep their order.   *)
(* Timers are countdowns, not dates: the state space is finite without a   *)
(* bound on the length of a behaviour, which liveness checking needs.      *)
(***************************************************************************)
EXTENDS Integers, FiniteSets

CONSTANTS
    Persons,      \* the trusted persons
    Partial,      \* those who at first hold shares of only some capsules
    K,            \* confirmations needed (Readiness.confirmationsNeeded)
    Day,          \* units in a day; the check-in time is the start of a day
    Interval,     \* days from an answer to the scheduled check-in
    FinalWindow,  \* units: the answer window of the final check-in (1 hour)
    Waiting,      \* units: the waiting period
    Notice,       \* units: the interval of the waiting-period notices (24 h)
    NoticeRetry,  \* units: a notice no channel accepted is tried again (1 h)
    LateServer,   \* TRUE: the server may be down when an event becomes due
    Variant       \* "code" or the name of one broken rule

Variants == {"code", "quorum", "kept", "undelivered", "nopause",
             "stale-timer", "lost-event", "baseline", "stale-id",
             "early", "no-cancel",
             "report-counts", "report-stays", "report-rekey",
             "before-fix", "late-notice", "late-end", "late-step", "late-final",
             "late-night", "observed"}

\* The rules for late events (LateEvents, section 13.4).  "before-fix" is the
\* code before them; the other "late-" variants miss one rule each.
\* "observed" has the rules of the code; only its observer notes more (Tick).
Rule(name) == Variant \notin {"before-fix", name}

ASSUME /\ Partial \subseteq Persons
       /\ K \in 1..Cardinality(Persons)
       /\ {Day, Interval, FinalWindow, Waiting, Notice, NoticeRetry} \subseteq Nat \ {0}
       /\ NoticeRetry <= Notice /\ Notice <= Waiting
       /\ LateServer \in BOOLEAN
       /\ Variant \in Variants

VARIABLES
    \* The row of activation_process and the confirmations (the database).
    state,     \* ActivationStore.Process.state
    stage,     \* the last check-in sent, in CHECK_IN_PENDING
    due,       \* due_event
    left,      \* due_at minus now; 0 = due now, -1 = overdue
    endsIn,    \* waiting_ends_at minus now, 0 when it is past
    paused,    \* waiting_paused
    conf,      \* person -> "none", "counted" or "uncounted"
    started,   \* started_by: what asked the trusted persons, "SILENCE" or "REPORT"
    oldKeys,   \* the capsule keys of a cancelled episode are still in use
    \* The server process.
    up,        \* the server runs
    picked,    \* the event DueEvents.processDue read, before the owner lock
    \* The world.
    hour,      \* the unit of the day, 0..Day-1; 0 is the check-in time
    person,    \* person -> "able", "partial" or "lost"
    stale,     \* there was a cancellation: an old signed confirmation exists
    recipient, \* a recipient of the capsules has a VERIFIED key
    settled,   \* from now on nothing goes wrong and the owner is silent (S4)
    \* The observer.  The rules above never read these.
    open,      \* the check-in whose accepted message waits for an answer
    sinceSent, \* time since that message was accepted
    full,      \* accepted check-ins in a row that stayed unanswered
    reported,  \* a trusted person reported the event in this episode (FR-ACT-17)
    given,     \* able persons who confirmed in this episode, not withdrawn
    waited,    \* unbroken waiting time since the owner was told; -1 = none
    sinceTold, \* time since the last accepted waiting-period notice
    stopped,   \* the owner answered or cancelled, no new escalation yet
    flaws      \* what a server that was down took away, see Tick

row      == <<state, stage, due, left, endsIn, paused, conf, started, oldKeys>>
server   == <<up, picked>>
world    == <<hour, person, stale, settled, recipient>>
ghostCheck == <<open, sinceSent, full>>
ghostWait  == <<waited, sinceTold>>
observer == <<ghostCheck, reported, given, ghostWait, stopped, flaws>>
vars     == <<row, server, world, observer>>

Max(a, b) == IF a > b THEN a ELSE b
Min(a, b) == IF a < b THEN a ELSE b

Able == {p \in Persons : person[p] = "able"}
\* Readiness.enoughTrustedPersons
Enough == Cardinality(Able) >= K
\* ReleaseStore.count: a person counts at most once
Counted(c) == Cardinality({p \in Persons : c[p] = "counted"})
Needed == IF Variant = "quorum" THEN K - 1 ELSE K
NoConf == [p \in Persons |-> "none"]

\* The step length the requirements state (FR-ACT-03).
Nominal(s) == CASE s = "SCHEDULED" -> 2 * Day
                [] s = "REPEATED"  -> Day
                [] s = "FINAL"     -> FinalWindow
                [] OTHER           -> 0

(***************************************************************************)
(* Due times                                                               *)
(***************************************************************************)
\* ActivationEngine.stepAfter: that many days after today's DATE, at the
\* check-in time
StepAfter(days) == days * Day - hour
\* ActivationEngine.nextStep: a step sent later in the day would get a shorter
\* window, so the next one moves to the next day
NextStep(days) == IF hour > 0 /\ Rule("late-step") THEN StepAfter(days + 1)
                                                   ELSE StepAfter(days)
\* ActivationEngine.retryAt: the next check-in time
RetryAt == Day - hour

Schedule(event, units) == due' = event /\ left' = units
NoTimer == due' = "none" /\ left' = 0

(***************************************************************************)
(* The observer                                                            *)
(***************************************************************************)
\* The process leaves the current check-in step for step s (or for the
\* confirmations, s = "none"); accepted: a channel took the new message.
ObserveStep(s, accepted) ==
    LET ended == open # "none" /\ open = stage
        short == ended /\ sinceSent < Nominal(open)
        first == s = "SCHEDULED"
        again == s = stage        \* the final check-in goes out again
    IN /\ full' = IF first THEN 0 ELSE IF ended /\ ~again THEN full + 1 ELSE full
       /\ flaws' = (IF first THEN {}
                    ELSE IF again THEN flaws \ {"unheard-final", "late-final"}
                    ELSE flaws)
                   \cup (IF short /\ ~first /\ ~again THEN {"short"} ELSE {})
       /\ open' = IF accepted THEN s ELSE "none"
       /\ sinceSent' = 0
       /\ stopped' = IF first THEN FALSE ELSE stopped

\* The owner answered or cancelled.
ObserveStop == /\ stopped' = TRUE /\ open' = "none" /\ sinceSent' = 0
               /\ reported' = FALSE

\* A waiting-period notice; restarted: it announced a new full period.
ObserveNotice(accepted, restarted, f) ==
    IF accepted
    THEN /\ waited' = IF waited = -1 \/ restarted THEN 0 ELSE waited
         /\ flaws' = IF waited = -1 \/ restarted THEN f \ {"gap", "late-end", "unheard-end"}
                                                        ELSE f
         /\ sinceTold' = 0
    ELSE /\ waited' = -1 /\ sinceTold' = 0 /\ flaws' = f

(***************************************************************************)
(* Release.notice, called by startWaiting, WAITING_NOTICE, late WAITING_END *)
(***************************************************************************)
Notify(ok, wasPaused, ends, overdue) ==
    LET restart == wasPaused \/ (overdue /\ Rule("late-notice"))
        newEnd  == IF restart THEN Waiting ELSE ends
        goesOn  == ok \/ Variant = "nopause"
    IN /\ IF goesOn
          THEN /\ paused' = FALSE
               /\ endsIn' = newEnd
               /\ IF Notice < newEnd THEN Schedule("WAITING_NOTICE", Notice)
                                     ELSE Schedule("WAITING_END", newEnd)
          ELSE /\ paused' = TRUE
               /\ endsIn' = ends
               /\ Schedule("WAITING_NOTICE", NoticeRetry)
       /\ ObserveNotice(ok, restart, flaws)

\* Release.release
DoRelease ==
    /\ state' = "RELEASED" /\ stage' = "none"
    /\ paused' = FALSE /\ endsIn' = 0
    /\ NoTimer

(***************************************************************************)
(* The owner                                                               *)
(***************************************************************************)
OwnerActs == up /\ ~settled

\* ActivationEngine.arm
OwnerArms ==
    /\ OwnerActs /\ state = "NOT_ARMED"
    /\ Enough /\ ~oldKeys /\ recipient                 \* Readiness.issues
    /\ state' = "ACTIVE"
    /\ Schedule("SEND_SCHEDULED", StepAfter(Interval))
    /\ UNCHANGED <<stage, endsIn, paused, conf, started, oldKeys, server, world, observer>>

\* ActivationEngine.checkIn, answerByLink, answerByTelegram
AnswerAllowed == state \in {"ACTIVE", "CHECK_IN_PENDING"}
OwnerAnswers ==
    /\ OwnerActs /\ AnswerAllowed
    /\ state' = "ACTIVE" /\ stage' = "none"
    /\ Schedule("SEND_SCHEDULED", StepAfter(Interval))
    /\ ObserveStop
    /\ UNCHANGED <<endsIn, paused, conf, started, oldKeys, server, world, full, given,
                   ghostWait, flaws>>

\* ActivationEngine.cancel, Confirmations.cancelled
CancelAllowed == state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD"}
OwnerCancels ==
    /\ OwnerActs /\ CancelAllowed
    /\ Variant = "no-cancel" => ~paused
    /\ state' = "ACTIVE" /\ stage' = "none"
    /\ endsIn' = 0 /\ paused' = FALSE
    /\ conf' = IF Variant = "kept" THEN conf ELSE NoConf
    /\ started' = "none"
    /\ oldKeys' = TRUE
    /\ stale' = TRUE
    /\ Schedule("SEND_SCHEDULED", StepAfter(Interval))
    /\ ObserveStop
    /\ UNCHANGED <<server, hour, person, settled, recipient, full, given, ghostWait, flaws>>

\* Capsules.commit of shares: refused during an activation and, after a
\* cancellation, without a new key version (ActivationPhase.requireNoRekey).
\* Persons in fixed had lost their key, registered a new one (PersonKeys.
\* replace) and were verified by the owner before this commit.  The same
\* holds for a recipient.
OwnerCommitsShares ==
    /\ OwnerActs /\ state \in {"NOT_ARMED", "ACTIVE"}
    /\ \E fixed \in SUBSET {p \in Persons : person[p] = "lost"} :
          LET new == [p \in Persons |-> IF person[p] = "lost" /\ p \notin fixed
                                        THEN "lost" ELSE "able"]
          IN /\ Cardinality({p \in Persons : new[p] = "able"}) >= K
             /\ person' = new
    /\ oldKeys' = FALSE /\ recipient' = TRUE
    /\ UNCHANGED <<state, stage, due, left, endsIn, paused, conf, started, server, hour,
                   stale, settled, observer>>

(***************************************************************************)
(* The trusted persons                                                     *)
(***************************************************************************)
\* ActivationEngine.report (FR-ACT-17): a person whose confirmation would count
\* reports the event.  The trusted persons are asked at once, without missed
\* check-ins.  The report is no confirmation.  In AWAITING_CONFIRMATION it
\* changes nothing; in the other states it is refused.
ReportWindow == Day     \* 24 hours
PersonReports(p) ==
    /\ up /\ AnswerAllowed
    /\ person[p] = "able"
    /\ ~oldKeys \/ Variant = "report-rekey"
    /\ state' = "AWAITING_CONFIRMATION" /\ stage' = "none" /\ started' = "REPORT"
    /\ Schedule("REPORT_EXPIRED", ReportWindow)
    /\ conf' = IF Variant = "report-counts" THEN [conf EXCEPT ![p] = "counted"] ELSE conf
    /\ reported' = TRUE /\ given' = {} /\ stopped' = FALSE /\ flaws' = {}
    /\ open' = "none" /\ sinceSent' = 0 /\ full' = 0
    /\ waited' = -1 /\ sinceTold' = 0
    /\ UNCHANGED <<endsIn, paused, oldKeys, server, world>>

\* Confirmations.submit with the current activation ID, and
\* Release.startWaiting when it completes the quorum.  A second confirmation
\* of the same person replaces the first one (ReleaseStore.confirm).  Without
\* a recipient who has a VERIFIED key there is no task: 404 (Confirmations.task).
PersonConfirms(p) ==
    /\ up /\ state = "AWAITING_CONFIRMATION"
    /\ person[p] # "lost" /\ recipient
    /\ conf' = [conf EXCEPT ![p] = IF person[p] = "able" THEN "counted"
                                                         ELSE "uncounted"]
    /\ given' = IF person[p] = "able" THEN given \cup {p} ELSE given
    /\ IF Counted(conf') >= Needed
       THEN /\ state' = "WAITING_PERIOD"
            /\ \E ok \in BOOLEAN : (settled => ok) /\ Notify(ok, FALSE, Waiting, FALSE)
       ELSE UNCHANGED <<state, due, left, endsIn, paused, ghostWait, flaws>>
    /\ UNCHANGED <<stage, started, oldKeys, server, world, ghostCheck, reported, stopped>>

\* Confirmations.submit with the activation ID of a cancelled episode:
\* 409 STALE_ACTIVATION, nothing changes
PersonSendsStaleConfirmation(p) ==
    /\ up /\ stale /\ state = "AWAITING_CONFIRMATION"
    /\ person[p] # "lost"
    /\ IF Variant = "stale-id"
       THEN /\ conf' = [conf EXCEPT ![p] = "counted"]
            /\ UNCHANGED <<state, stage, due, left, endsIn, paused, started, oldKeys,
                           server, world, observer>>
       ELSE UNCHANGED vars

\* Confirmations.withdraw: only before the waiting period.  When nobody stands
\* behind a report any more, it ends unless somebody confirms in time.
PersonWithdraws(p) ==
    /\ up /\ ~settled /\ state = "AWAITING_CONFIRMATION" /\ conf[p] # "none"
    /\ conf' = [conf EXCEPT ![p] = "none"]
    /\ given' = given \ {p}
    /\ IF started = "REPORT" /\ conf' = NoConf /\ Variant # "report-stays"
       THEN Schedule("REPORT_EXPIRED", ReportWindow)
       ELSE UNCHANGED <<due, left>>
    /\ UNCHANGED <<state, stage, endsIn, paused, started, oldKeys, server,
                   world, ghostCheck, reported, ghostWait, stopped, flaws>>

\* PersonKeys.reportLost, possible in every state
PersonLosesKey(p) ==
    /\ up /\ ~settled /\ person[p] # "lost" /\ state # "RELEASED"
    /\ person' = [person EXCEPT ![p] = "lost"]
    /\ UNCHANGED <<row, server, hour, stale, settled, recipient, observer>>

\* PersonKeys.reportLost by the last recipient who had a VERIFIED key
RecipientLosesKey ==
    /\ up /\ ~settled /\ recipient /\ state # "RELEASED"
    /\ recipient' = FALSE
    /\ UNCHANGED <<row, server, hour, person, stale, settled, observer>>

(***************************************************************************)
(* The server                                                              *)
(***************************************************************************)
\* ActivationEngine.stop
Stop == /\ state' = "NOT_ARMED" /\ stage' = "none" /\ NoTimer

\* ActivationEngine.trustChanged: a separate transaction after the commit,
\* so it can come late or be lost; there is no fairness on it
TrustChangedStops ==
    /\ up /\ state = "ACTIVE" /\ ~Enough
    /\ Stop
    /\ UNCHANGED <<endsIn, paused, conf, started, oldKeys, server, world, observer>>

IsDue == due # "none" /\ left <= 0

\* DueEvents.processDue: ActivationStore.nextDue, read before the owner lock
PicksDueEvent ==
    /\ up /\ picked = "none" /\ IsDue
    /\ picked' = due
    /\ UNCHANGED <<row, up, world, observer>>

\* ActivationEngine.send.  A failed sending is tried again as event retry.
Send(s, retry) ==
    \E ok \in BOOLEAN :
        /\ settled => ok
        /\ IF ok \/ Variant = "undelivered"
           THEN /\ state' = "CHECK_IN_PENDING" /\ stage' = s
                /\ CASE s = "SCHEDULED" -> Schedule("SEND_REPEATED", NextStep(2))
                     [] s = "REPEATED"  -> Schedule("SEND_FINAL", NextStep(1))
                     [] s = "FINAL"     -> Schedule("FINAL_EXPIRED", FinalWindow)
                /\ ObserveStep(s, ok)
           ELSE /\ Schedule(retry, RetryAt)
                /\ UNCHANGED <<state, stage, ghostCheck, stopped, flaws>>
        /\ UNCHANGED <<endsIn, paused, started, reported, given, ghostWait>>

\* ActivationEngine.finalAtNextCheckInTime: nothing is sent now, so the last
\* accepted check-in can still be answered until then
Postpone == /\ Schedule("SEND_FINAL", RetryAt)
            /\ UNCHANGED <<state, stage, endsIn, paused, started, reported, given,
                           ghostWait, ghostCheck, stopped, flaws>>

\* ActivationEngine.process, SEND_FINAL
SendFinal == IF left < 0 /\ Rule("late-night") THEN Postpone
                                              ELSE Send("FINAL", due)

\* ActivationEngine.process, FINAL_EXPIRED
FinalExpired ==
    IF oldKeys /\ Variant # "early"
    THEN \* FR-CRY-18: nobody is asked before new keys; only an answer helps
         /\ NoTimer
         /\ UNCHANGED <<state, stage, endsIn, paused, started, reported, given,
                        ghostWait, ghostCheck, stopped, flaws>>
    ELSE IF left < 0 /\ Rule("late-final")
    THEN \* the owner could not answer: the final check-in goes out again
         IF Rule("late-night") THEN Postpone ELSE Send("FINAL", "SEND_FINAL")
    ELSE /\ ObserveStep("none", FALSE)
         /\ started' = "SILENCE" /\ UNCHANGED reported
         /\ given' = {}
         /\ waited' = -1 /\ sinceTold' = 0
         /\ IF Variant = "baseline"
            THEN DoRelease
            ELSE /\ state' = "AWAITING_CONFIRMATION" /\ stage' = "none"
                 /\ NoTimer
                 /\ UNCHANGED <<endsIn, paused>>

\* ActivationEngine.reportExpired: a report that nobody confirmed ends, and the
\* check-ins go on.  The next one is due at its old time, or at the next
\* check-in time when that has passed; the model allows every such day.
ReportExpired ==
    IF conf # NoConf \/ Variant = "report-stays"
    THEN NoTimer /\ UNCHANGED <<state, stage, endsIn, paused, started, observer>>
    ELSE IF left < 0
    THEN \* the server was down, so the trusted persons could not confirm
         /\ Schedule("REPORT_EXPIRED", ReportWindow)
         /\ UNCHANGED <<state, stage, endsIn, paused, started, observer>>
    ELSE /\ IF Enough
            THEN /\ state' = "ACTIVE" /\ stage' = "none"
                 /\ \E days \in 1..Interval : Schedule("SEND_SCHEDULED", StepAfter(days))
            ELSE Stop
         /\ started' = "none"
         /\ ObserveStop
         /\ UNCHANGED <<endsIn, paused, full, given, ghostWait, flaws>>

Skip == UNCHANGED <<row, observer>>

\* ActivationEngine.process: under the owner lock the row is read again, and
\* an event that changed meanwhile is skipped
ProcessesDueEvent ==
    /\ up /\ picked # "none"
    /\ picked' = "none"
    /\ IF picked = due /\ left <= 0
       THEN /\ UNCHANGED <<conf, oldKeys>>
            /\ CASE picked = "SEND_SCHEDULED" ->
                        IF Enough THEN Send("SCHEDULED", due)
                        ELSE Stop /\ UNCHANGED <<endsIn, paused, started, observer>>
                 [] picked = "SEND_REPEATED" -> Send("REPEATED", due)
                 [] picked = "SEND_FINAL"    -> SendFinal
                 [] picked = "FINAL_EXPIRED" -> FinalExpired
                 [] picked = "REPORT_EXPIRED" -> ReportExpired
                 [] picked = "WAITING_NOTICE" ->
                        /\ \E ok \in BOOLEAN :
                              (settled => ok) /\ Notify(ok, paused, endsIn, left < 0)
                        /\ UNCHANGED <<state, stage, started, ghostCheck, reported, given, stopped>>
                 [] picked = "WAITING_END" ->                 \* Release.end
                        IF left < 0 /\ Rule("late-end")
                        THEN /\ \E ok \in BOOLEAN :
                                   (settled => ok) /\ Notify(ok, TRUE, endsIn, TRUE)
                             /\ UNCHANGED <<state, stage, started, ghostCheck, reported, given, stopped>>
                        ELSE IF paused
                        THEN /\ Schedule("WAITING_NOTICE", 0)
                             /\ UNCHANGED <<state, stage, endsIn, paused, started, observer>>
                        ELSE DoRelease /\ UNCHANGED <<started, observer>>
       ELSE IF Variant = "stale-timer" /\ picked = "WAITING_END"
            THEN DoRelease /\ UNCHANGED <<conf, started, oldKeys, observer>>
            ELSE Skip
    /\ UNCHANGED <<up, world>>

\* The server stops at any moment; an open transaction is rolled back.  The
\* row survives, because the due event is stored with the state (ADR 0006).
ServerStops ==
    /\ up /\ ~settled /\ state # "RELEASED"
    /\ up' = FALSE /\ picked' = "none"
    /\ IF Variant = "lost-event"
       THEN NoTimer /\ UNCHANGED <<state, stage, endsIn, paused, conf, started, oldKeys>>
       ELSE UNCHANGED row
    /\ UNCHANGED <<world, observer>>

ServerStarts == /\ ~up /\ up' = TRUE /\ UNCHANGED <<row, picked, world, observer>>

(***************************************************************************)
(* Time                                                                    *)
(***************************************************************************)
\* A running server handles a due event before the next unit begins (the job
\* runs every second).  A stopped one lets it become overdue (LateServer);
\* overdue by a unit is late, a shorter delay is inside the tolerance.
\* flaws: "short"  a check-in window shorter than FR-ACT-03 states
\*        "gap"    a required waiting-period notice was missing
\*        "late-final", "late-end"        overdue while the server was down
\*        "unheard-final", "unheard-end"  the server was down during the whole
\*                 final window, or from the last notice to the end
\* Only with Variant = "observed", and not a flaw:
\*        "chance", "chance-wait"  the server ran for a unit of time after the
\*                 first check-in, or in the waiting period
Tick ==
    /\ picked = "none"
    /\ IsDue => ~up /\ LateServer
    /\ hour' = (hour + 1) % Day
    /\ IF state = "RELEASED"
       THEN UNCHANGED <<left, endsIn, sinceSent, waited, sinceTold, flaws>>
       ELSE /\ left' = IF due = "none" THEN 0 ELSE Max(-1, left - 1)
            /\ endsIn' = Max(0, endsIn - 1)
            /\ sinceSent' = IF open = "none" THEN 0 ELSE Min(2 * Day, sinceSent + 1)
            /\ waited' = IF waited = -1 THEN -1 ELSE Min(Waiting, waited + 1)
            /\ sinceTold' = IF waited = -1 THEN 0 ELSE Min(Notice, sinceTold + 1)
            /\ flaws' = (IF due = "WAITING_END" /\ up THEN flaws \ {"unheard-end"} ELSE flaws)
                 \cup (IF state = "WAITING_PERIOD" /\ waited \in 0..(Waiting - 1)
                          /\ sinceTold >= Notice THEN {"gap"} ELSE {})
                 \cup (IF due = "FINAL_EXPIRED" /\ ~up
                       THEN {IF left > 0 THEN "unheard-final" ELSE "late-final"} ELSE {})
                 \cup (IF due = "WAITING_END" /\ ~up /\ sinceTold = 0
                       THEN {"unheard-end"} ELSE {})
                 \cup (IF due = "WAITING_END" /\ ~up /\ left <= 0
                       THEN {"late-end"} ELSE {})
                 \cup (IF Variant = "observed" /\ up /\ state \in
                              {"CHECK_IN_PENDING", "AWAITING_CONFIRMATION", "WAITING_PERIOD"}
                       THEN {"chance"} \cup (IF state = "WAITING_PERIOD"
                                             THEN {"chance-wait"} ELSE {}) ELSE {})
    /\ UNCHANGED <<state, stage, due, paused, conf, started, oldKeys, server, person,
                   stale, settled, recipient, open, full, reported, given, stopped>>

\* The premise of S4 becomes true: from now on the owner is silent, channels
\* accept messages, the server does not stop again, nobody loses a key or
\* withdraws.  It may happen at any moment, or never.
Settles == ~settled /\ settled' = TRUE
           /\ UNCHANGED <<row, server, hour, person, stale, recipient, observer>>

(***************************************************************************)
Init ==
    /\ state = "NOT_ARMED" /\ stage = "none" /\ due = "none" /\ left = 0
    /\ endsIn = 0 /\ paused = FALSE /\ conf = NoConf
    /\ started = "none" /\ oldKeys = FALSE /\ reported = FALSE
    /\ up = TRUE /\ picked = "none"
    /\ hour \in 0..(Day - 1)
    /\ person = [p \in Persons |-> IF p \in Partial THEN "partial" ELSE "able"]
    /\ stale = FALSE /\ settled = FALSE /\ recipient = TRUE
    /\ open = "none" /\ sinceSent = 0 /\ full = 0 /\ given = {}
    /\ waited = -1 /\ sinceTold = 0 /\ stopped = FALSE /\ flaws = {}

Next ==
    \/ OwnerArms \/ OwnerAnswers \/ OwnerCancels \/ OwnerCommitsShares
    \/ \E p \in Persons : \/ PersonConfirms(p) \/ PersonWithdraws(p)
                          \/ PersonSendsStaleConfirmation(p) \/ PersonLosesKey(p)
                          \/ PersonReports(p)
    \/ RecipientLosesKey
    \/ TrustChangedStops \/ PicksDueEvent \/ ProcessesDueEvent
    \/ ServerStops \/ ServerStarts
    \/ Tick \/ Settles

Safety == Init /\ [][Next]_vars

\* The fairness assumptions of S4: time passes, a stopped server starts, the
\* job runs, and every person who is able and is asked again and again confirms
\* in the end (strong fairness: a report that nobody confirms ends, so the
\* chance to confirm can come and go).  Nothing is assumed about the owner,
\* about losses of keys, about reports or about Settles.
ServerFairness ==
    /\ WF_vars(Tick) /\ WF_vars(ServerStarts)
    /\ WF_vars(PicksDueEvent) /\ WF_vars(ProcessesDueEvent)
Confirms(p) == person[p] = "able" /\ PersonConfirms(p)

Spec == Safety /\ ServerFairness /\ \A p \in Persons : SF_vars(Confirms(p))
\* The persons may confirm too late every time (a limit, see below).
WeakSpec == Safety /\ ServerFairness /\ \A p \in Persons : WF_vars(Confirms(p))
\* Nothing is assumed about the trusted persons.
ServerSpec == Safety /\ ServerFairness

(***************************************************************************)
(* The properties                                                          *)
(***************************************************************************)
TypeOK ==
    /\ state \in {"NOT_ARMED", "ACTIVE", "CHECK_IN_PENDING",
                  "AWAITING_CONFIRMATION", "WAITING_PERIOD", "RELEASED"}
    /\ stage \in {"none", "SCHEDULED", "REPEATED", "FINAL"}
    /\ (stage # "none") <=> (state = "CHECK_IN_PENDING")
    /\ due \in {"none", "SEND_SCHEDULED", "SEND_REPEATED", "SEND_FINAL",
                "FINAL_EXPIRED", "REPORT_EXPIRED", "WAITING_NOTICE", "WAITING_END"}
    /\ started \in {"none", "SILENCE", "REPORT"}
    /\ (started = "none") <=> (state \in {"NOT_ARMED", "ACTIVE", "CHECK_IN_PENDING"})
    /\ left \in -1..Max((Interval + 1) * Day, Max(3 * Day, Waiting))
    /\ endsIn \in 0..Waiting /\ paused \in BOOLEAN
    /\ conf \in [Persons -> {"none", "counted", "uncounted"}]
    /\ person \in [Persons -> {"able", "partial", "lost"}]
    /\ {oldKeys, up, stale, settled, recipient, stopped, reported} \subseteq BOOLEAN
    /\ hour \in 0..(Day - 1) /\ full \in 0..3 /\ given \subseteq Persons
    /\ waited \in -1..Waiting /\ flaws \subseteq {"short", "gap",
           "late-final", "late-end", "unheard-final", "unheard-end",
           "chance", "chance-wait"}

Asked    == state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD", "RELEASED"}
Released == state = "RELEASED"

\* S1 Quorum: k different persons who were able to confirm did so in this
\* episode, and did not withdraw before the waiting period began.
S1 == state \in {"WAITING_PERIOD", "RELEASED"} => Cardinality(given) >= K

\* S2 Warned waiting.
\* (a) a trusted person reported the event (FR-ACT-17), or three accepted
\*     check-ins stayed unanswered through their windows, and no window was
\*     shorter than FR-ACT-03 states;
S2a == Released => reported \/ (full = 3 /\ "short" \notin flaws)
\* (b) the full waiting period passed without a break after an accepted
\*     notice that announced it, and no required notice was missing.
S2b == Released => waited >= Waiting /\ "gap" \notin flaws
S2  == S2a /\ S2b
\* What was left of S2 before the rules for late events.
S2Core == Released => (reported \/ full = 3) /\ waited >= Waiting

\* The rules for late events in addition to S2: nobody is asked after a late
\* end of the final window, and nothing is released after a late end of the
\* waiting period.
NoLateDecision == /\ Asked => "late-final" \notin flaws
                  /\ Released => "late-end" \notin flaws
\* The final check-in goes out only at the check-in time (FR-NOT-09), and the
\* late end of its window sends nothing, so the old button and link still answer.
FinalAtCheckInTime ==
    [][ /\ (due = "SEND_FINAL" /\ due' = "FINAL_EXPIRED") => hour = 0
        /\ (due = "FINAL_EXPIRED" /\ due' = "FINAL_EXPIRED") => left' <= left ]_vars
\* The owner has at least one unit between the last notice and the release.
TimeToCancel   == Released => sinceTold > 0

\* S3 Owner's stop.
S3 == /\ up /\ ~settled /\ AnswerAllowed => ENABLED OwnerAnswers
      /\ up /\ ~settled /\ CancelAllowed => ENABLED OwnerCancels
      \* a stopped episode asks nobody and never releases; only a new check-in or
      \* a new report begins another one
      /\ Asked => ~stopped
      \* only confirmations of this episode count
      /\ state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD"} =>
            {p \in Persons : conf[p] = "counted"} \subseteq given
      \* no request to trusted persons before new keys
      /\ Asked => ~oldKeys
\* What an answer and a cancellation do.
S3Effect == [][ /\ OwnerAnswers => state' = "ACTIVE"
                /\ OwnerCancels => state' = "ACTIVE" /\ conf' = NoConf /\ oldKeys' ]_vars
\* RELEASED is final, so "never releases" is not undone later.
Final == [][Released => state' = "RELEASED"]_vars

\* S4 Progress.
CanProgress == settled /\ state # "NOT_ARMED" /\ Enough
S4 == (CanProgress /\ ~oldKeys /\ recipient) ~> Released

\* S5 Report without support: a report that nobody confirms does not stay; the
\* process leaves AWAITING_CONFIRMATION, whatever the trusted persons do.
Unsupported == state = "AWAITING_CONFIRMATION" /\ started = "REPORT" /\ conf = NoConf
S5 == (settled /\ Unsupported) ~> ~Unsupported

(***************************************************************************)
(* Statements that must be FALSE.  The first group shows that the states   *)
(* the properties talk about are reachable.                                *)
(***************************************************************************)
NeverReleased         == ~Released
NeverPaused           == ~paused
NeverCancelledWaiting == [][~(state = "WAITING_PERIOD" /\ OwnerCancels)]_vars
NeverReleasedAfterCancellation == ~(Released /\ stale)
NeverReleasedAfterPause == [][~(paused /\ state = "WAITING_PERIOD" /\ ~paused'
                                 /\ state' = "WAITING_PERIOD")]_vars
NeverStoppedForTooFew == [][~(state = "ACTIVE" /\ state' = "NOT_ARMED")]_vars
NeverUncounted        == \A p \in Persons : conf[p] # "uncounted"
NeverSkipped == [][~(ProcessesDueEvent /\ picked # due)]_vars
NeverReleasedAfterReport == ~(Released /\ reported)
NeverReleasedAfterSilence == ~(Released /\ ~reported)
NeverReportEnded == [][~(started = "REPORT" /\ state' = "ACTIVE" /\ ~oldKeys')]_vars
NeverReportStopped == [][~(started = "REPORT" /\ state' = "NOT_ARMED")]_vars

\* The second group describes limits of the code: an outage that ends before
\* the event is late is not seen.
FinalWindowHeard == Asked => "unheard-final" \notin flaws
LastDayHeard     == Released => "unheard-end" \notin flaws
\* The owner had a unit of time with a running server at all, or to cancel in
\* the waiting period (Variant = "observed").
ChanceAtAll    == Released => "chance" \in flaws
ChanceToCancel == Released => "chance-wait" \in flaws
\* Progress without the condition on new keys after a cancellation, and
\* without the condition on the recipients.
S4WithoutNewKeys   == (CanProgress /\ recipient) ~> Released
S4WithoutRecipient == (CanProgress /\ ~oldKeys) ~> Released

\* What a printed counterexample shows.
Short == [state |-> state, stage |-> stage, due |-> due, left |-> left,
          up |-> up, picked |-> picked, conf |-> conf, person |-> person,
          started |-> started, reported |-> reported, paused |-> paused, endsIn |-> endsIn, oldKeys |-> oldKeys,
          settled |-> settled, recipient |-> recipient, full |-> full, given |-> given,
          waited |-> waited, stopped |-> stopped, flaws |-> flaws]
=============================================================================
