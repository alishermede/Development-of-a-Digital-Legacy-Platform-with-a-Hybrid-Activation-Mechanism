import type { Activation } from "./cabinet-api";

/** A result message and the state of the process that it describes. */
export type ProcessNote = { text: string; error?: boolean; process?: string };

/** Changes when a message about the process may stop being true. */
export const processKey = (
  activation?: Pick<Activation, "state" | "rekeyRequired">,
) => activation && `${activation.state} ${activation.rekeyRequired}`;

/** The message while the process is still in the state that the message describes. */
export function currentNote(
  note: ProcessNote | undefined,
  process: string | undefined,
) {
  return note && (!note.process || !process || note.process === process)
    ? note
    : undefined;
}
