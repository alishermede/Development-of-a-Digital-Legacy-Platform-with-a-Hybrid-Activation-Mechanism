/** Original CSS paper composition. Decorative, with no account data or status. */
export function ArchiveScene({
  kind = "letter",
}: {
  kind?: "letter" | "people";
}) {
  return (
    <div className={`archive-scene archive-scene--${kind}`} aria-hidden="true">
      <div className="archive-scene__orbit" />
      <div className="archive-scene__folio archive-scene__folio--back" />
      <div className="archive-scene__folio archive-scene__folio--middle">
        <span className="archive-scene__rule" />
        <span className="archive-scene__rule" />
        <span className="archive-scene__rule archive-scene__rule--short" />
      </div>
      {kind === "letter" ? (
        <div className="archive-scene__envelope">
          <div className="archive-scene__inside" />
          <div className="archive-scene__face" />
          <div className="archive-scene__fold" />
          <span className="archive-scene__seal">
            <svg viewBox="0 0 30 30" fill="none">
              <path
                d="M9 22C8 12 12 7 23 6C23 17 19 22 11 20M8 24L18 13"
                stroke="currentColor"
                strokeWidth="1.5"
                strokeLinecap="round"
              />
            </svg>
          </span>
        </div>
      ) : (
        <div className="archive-scene__address">
          <span className="archive-scene__portrait">
            <svg viewBox="0 0 60 60" fill="none">
              <circle cx="30" cy="22" r="9" fill="currentColor" />
              <path d="M13 48C13 29 47 29 47 48" fill="currentColor" />
            </svg>
          </span>
          <span className="archive-scene__rule" />
          <span className="archive-scene__rule archive-scene__rule--short" />
          <span className="archive-scene__index" />
        </div>
      )}
      <span className="archive-scene__caption">MURA / ЛИЧНЫЙ АРХИВ</span>
    </div>
  );
}
