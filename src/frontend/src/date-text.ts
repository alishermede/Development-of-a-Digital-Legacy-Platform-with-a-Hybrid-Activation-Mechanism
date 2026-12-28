/** Chrome has no Kazakh month names and shows "M02" instead of them. */
const KAZAKH_MONTHS =
  "қаңтар ақпан наурыз сәуір мамыр маусым шілде тамыз қыркүйек қазан қараша желтоқсан".split(
    " ",
  );

/** Date and time in words, in the time zone of the device. */
export function dateText(iso: string, language: string): string {
  const date = new Date(iso);
  const time = date.toLocaleTimeString("ru-RU", {
    hour: "2-digit",
    minute: "2-digit",
  });
  if (language === "kk")
    return `${date.getFullYear()} жылғы ${date.getDate()} ${KAZAKH_MONTHS[date.getMonth()]}, ${time}`;
  const day = date.toLocaleDateString("ru-RU", {
    day: "numeric",
    month: "long",
    year: "numeric",
  });
  return `${day}, ${time}`;
}
