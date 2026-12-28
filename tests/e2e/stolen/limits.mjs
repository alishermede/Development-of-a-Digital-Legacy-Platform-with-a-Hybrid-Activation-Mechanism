// Time limits, so that a hang ends with an error that names the step, and the stand can be taken down.

/** The result of the work, or an error when it has not ended in time. */
export async function limited(what, seconds, work) {
  let timer;
  const late = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error(`No end after ${seconds} s: ${what}`)), seconds * 1000);
  });
  try {
    return await Promise.race([work(), late]);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Ends the program when it runs longer than this, also when the browser does not close. Returns the function that
 * runs one step: it says the name of the step and limits it.
 */
export function programLimit(seconds) {
  let current = "the start";
  setTimeout(() => {
    console.error(`FAIL: no end after ${seconds} s, the last step was: ${current}`);
    process.exit(1);
  }, seconds * 1000).unref();
  return (what, limit, work) => {
    current = what;
    console.log(`step: ${what}`);
    return limited(what, limit, work);
  };
}
