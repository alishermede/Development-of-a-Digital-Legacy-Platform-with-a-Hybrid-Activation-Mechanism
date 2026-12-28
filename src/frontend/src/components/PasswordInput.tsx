import React, { useEffect, useState } from "react";
import { Eye, EyeOff } from "lucide-react";
import "./PasswordInput.css";

export function PasswordInput(
  props: Omit<React.InputHTMLAttributes<HTMLInputElement>, "type">,
) {
  const [visible, setVisible] = useState(false);
  useEffect(() => {
    if (!props.value || props.disabled) setVisible(false);
  }, [props.value, props.disabled]);
  return (
    <span className="password-field">
      <input {...props} type={visible ? "text" : "password"} />
      <button
        className="password-field__toggle"
        type="button"
        aria-label={visible ? "Скрыть пароль" : "Показать пароль"}
        disabled={props.disabled}
        onClick={() => setVisible((value) => !value)}
      >
        {visible ? (
          <EyeOff size={20} aria-hidden="true" />
        ) : (
          <Eye size={20} aria-hidden="true" />
        )}
      </button>
    </span>
  );
}
