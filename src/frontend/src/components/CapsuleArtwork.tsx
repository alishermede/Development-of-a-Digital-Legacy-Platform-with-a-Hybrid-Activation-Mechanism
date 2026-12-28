import { FileText, KeyRound, Mail } from 'lucide-react';

/** A type marker, never a preview of private capsule content. */
export function CapsuleArtwork({ category }: { category: string }) {
  const kind = category === 'Личное сообщение' ? 'letter' : category === 'Деловые доступы' || category === 'Учётные данные' ? 'access' : 'files';
  const Icon = kind === 'letter' ? Mail : kind === 'access' ? KeyRound : FileText;
  return <div className={`capsule-artwork artwork-${kind}`} aria-hidden="true">
    <div className="artwork-sheet sheet-back" />
    <div className="artwork-sheet sheet-front"><Icon size={42} strokeWidth={1.5} /></div>
  </div>;
}
