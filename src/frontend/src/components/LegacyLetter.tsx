/** Decorative sealed letter: no user content or security state is represented. */
export function LegacyLetter() {
  return (
    <svg
      className="legacy-letter"
      viewBox="0 0 540 420"
      fill="none"
      aria-hidden="true"
    >
      <ellipse
        cx="274"
        cy="355"
        rx="172"
        ry="21"
        fill="#09281f"
        opacity=".32"
      />
      <g className="legacy-letter__paper">
        <rect
          x="133"
          y="46"
          width="260"
          height="282"
          rx="8"
          fill="#cdd8bc"
          transform="rotate(8 263 187)"
        />
        <rect
          x="119"
          y="56"
          width="266"
          height="280"
          rx="8"
          fill="#fafbf5"
          transform="rotate(-6 252 196)"
        />
        <path
          d="M162 121L290 108M160 142L333 124M158 163L332 145M156 184L285 170"
          stroke="#b8c6b0"
          strokeWidth="4"
          strokeLinecap="round"
        />
      </g>
      <path
        d="M87 204L267 109L450 204V336C450 349 441 358 428 358H110C96 358 87 349 87 336V204Z"
        fill="#dce4cc"
      />
      <path
        d="M87 204L251 300C261 306 274 306 285 300L450 204"
        fill="#c7d3b6"
      />
      <path
        d="M87 337L218 261M450 337L317 261"
        stroke="#b6c6a4"
        strokeWidth="2"
      />
      <path
        d="M87 204L251 300C261 306 274 306 285 300L450 204"
        stroke="#eef2e5"
        strokeWidth="2"
      />
      <circle cx="268" cy="293" r="29" fill="#214d40" />
      <path
        d="M255 306C255 281 273 280 282 279C282 297 276 305 261 301M255 308L273 288"
        stroke="#e0e8d2"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}
