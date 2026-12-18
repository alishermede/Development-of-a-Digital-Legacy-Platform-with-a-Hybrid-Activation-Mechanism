import { Leaf } from "lucide-react";
import "./BrandMark.css";
export function BrandMark() {
  return (
    <span className="mura-wordmark">
      <Leaf aria-hidden="true" strokeWidth={1.65} />
      <span>MURA</span>
    </span>
  );
}
