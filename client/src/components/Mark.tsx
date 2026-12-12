export function Mark({ small = false }: { small?: boolean }) {
  return (
    <svg
      className={`brand-mark-image ${small ? "brand-mark-image-small" : ""}`}
      viewBox="0 0 512 512"
      role="img"
      aria-label="PulseForge mark"
    >
      <path fill="#202a31" d="M256 28 436 92v144c0 117-72 196-180 248C148 432 76 353 76 236V92L256 28Z" />
      <path fill="#465968" d="M256 62 401 113v122c0 95-56 161-145 208-89-47-145-113-145-208V113L256 62Z" />
      <path fill="#111418" d="M256 103 358 139v97c0 71-36 121-102 159-66-38-102-88-102-159v-97l102-36Z" />
      <path fill="none" stroke="#F2B84B" strokeLinecap="square" strokeLinejoin="miter" strokeWidth="24" d="M112 258h72l27-52 39 106 43-190 46 190 40-106 27 52h74" />
      <circle cx="112" cy="258" r="18" fill="#F2B84B" />
      <circle cx="400" cy="258" r="18" fill="#75A9C9" />
    </svg>
  );
}
