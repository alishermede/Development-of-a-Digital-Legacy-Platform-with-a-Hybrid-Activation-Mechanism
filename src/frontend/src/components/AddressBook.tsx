/** Original decorative address book. It contains no contact data or trust status. */
export function AddressBook() {
  return (
    <svg
      className="address-book"
      viewBox="0 0 400 270"
      fill="none"
      aria-hidden="true"
    >
      <ellipse
        cx="210"
        cy="235"
        rx="134"
        ry="13"
        fill="#214d40"
        opacity=".08"
      />
      <g className="address-book__back">
        <rect
          x="169"
          y="39"
          width="150"
          height="175"
          rx="12"
          transform="rotate(9 169 39)"
          fill="#c4d0b1"
        />
        <rect
          x="184"
          y="62"
          width="112"
          height="12"
          rx="6"
          transform="rotate(9 184 62)"
          fill="#e8eedd"
        />
      </g>
      <g className="address-book__front">
        <rect
          x="75"
          y="44"
          width="177"
          height="184"
          rx="13"
          transform="rotate(-7 75 44)"
          fill="#fafbf5"
          stroke="#c0cdb6"
        />
        <path
          d="M98 72V201"
          stroke="#ced9c1"
          strokeWidth="2"
          strokeDasharray="3 5"
        />
        <rect x="237" y="72" width="16" height="31" rx="4" fill="#66836a" />
        <rect x="241" y="110" width="16" height="31" rx="4" fill="#9eaf8c" />
        <circle cx="166" cy="108" r="27" fill="#e3ead6" />
        <circle cx="166" cy="101" r="8" fill="#8b9e7b" />
        <path d="M151 122C152 107 180 107 181 122" fill="#8b9e7b" />
        <path
          d="M132 160H205M132 177H188"
          stroke="#b6c5a9"
          strokeWidth="4"
          strokeLinecap="round"
        />
      </g>
      <circle cx="279" cy="191" r="30" fill="#214d40" />
      <circle cx="279" cy="184" r="8" stroke="#e6ecdc" strokeWidth="2" />
      <path
        d="M264 206C266 190 292 190 294 206"
        stroke="#e6ecdc"
        strokeWidth="2"
        strokeLinecap="round"
      />
    </svg>
  );
}
