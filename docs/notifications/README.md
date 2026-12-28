# Russian and Kazakh notification copy

DIP-46. Draft prepared 18 December 2026. messages.ru-kk.json is proposed copy for the existing backend templates; it is not automatically loaded by Java. Its {{name}} placeholders must be adapted to the existing format arguments. Do not change API behavior while applying copy edits.

Editorial pass against the eight classes on DIP-43-release (8f9c9d9):

| Source          | Suggested correction                                                                                                                                                                                                                                        |
| --------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| BotTexts        | The recipient welcome should say that the needed number of confirmations and the end of the waiting period are required, rather than imply that one confirmation is enough. Missed check-ins are not a condition (FR-ACT-17). The stated 14-day deletion promise needs the expiry job that #63 lists as unfinished; do not present it as verified behavior. |
| OwnerBotTexts   | Use «Бұл Telegram аккаунты» instead of «бұл Telegram». Use the same check-in button wording across clients.                                                                                                                                                 |
| AuthEmails      | «Бұл мекенжаймен аккаунт бұрыннан тіркелген» reads more naturally than «бұл мекенжайдың аккаунты бар». Keep the 24-hour confirmation limit.                                                                                                                 |
| PersonNotices   | Use «Қатысушы» as the fallback when a name has been deleted. Explain re-comparison and re-splitting without suggesting that a replaced key restores old ciphertext access.                                                                                  |
| InvitationSms   | Preserve owner name, roles, voluntariness and bot link. Do not add capsule titles or content.                                                                                                                                                               |
| SmsEmulator     | Use «Хабарламаларды тоқтату: /stop» to distinguish stopping delivery from deleting data. Keep the notice that these are Telegram messages, not real SMS.                                                                                                    |
| ActivationTexts | Use «Менде бәрі жақсы» consistently with the client button. Replace the user-facing k notation in the stopped notice with a plain statement about insufficient verified trusted persons.                                                                    |
| ReleaseTexts    | The end of waiting is not necessarily every capsule's delivery time: individual capsule delays still apply. The proposed notice makes that explicit.                                                                                                        |

This is an editorial review, not a claim of native-speaker approval or real-message testing. Aibyn or another fluent Kazakh speaker still needs to read the rendered messages on the stand. Check placeholders, line breaks and truncation with actual test names and links. No token, real contact, private key or capsule content belongs in this file.

The main bot and the SMS-emulator bot need distinct BotFather tokens. The user has not created them yet. Tokens must be handed to Alisher privately and kept outside the repository and YouTrack; public usernames may be recorded in the task.
