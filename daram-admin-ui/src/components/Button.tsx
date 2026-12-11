/// <reference types="vite/client" />
import React from 'react';
import { twMerge } from 'tailwind-merge';

export interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'primary' | 'secondary' | 'danger';
  size?: 'sm' | 'md';
  icon?: React.ReactNode;
}

const VARIANT_CLASS: Record<NonNullable<ButtonProps['variant']>, string> = {
  primary: 'bg-indigo-600 hover:bg-indigo-700 text-white',
  secondary: 'bg-white border border-slate-300 text-slate-700 hover:bg-slate-50',
  danger: 'bg-white border border-rose-300 text-rose-600 hover:bg-rose-50',
};

const SIZE_CLASS: Record<NonNullable<ButtonProps['size']>, string> = {
  sm: 'px-3 py-1.5 text-[13px]',
  md: 'px-4 py-2 text-sm',
};

const BASE_CLASS =
  'rounded-lg font-semibold inline-flex items-center gap-1.5 disabled:opacity-50 disabled:cursor-not-allowed focus-visible:ring-2 ring-indigo-500';

export const Button: React.FC<ButtonProps> = ({
  variant = 'secondary',
  size = 'md',
  icon,
  type = 'button',
  className,
  children,
  ...rest
}) => {
  const hasChildren = children !== undefined && children !== null && children !== false && children !== '';

  if (import.meta.env.DEV && !hasChildren && icon && !rest['aria-label']) {
    console.warn('[Button] 아이콘만 있는 버튼에는 aria-label이 필요합니다.');
  }

  return (
    <button
      type={type}
      className={twMerge(BASE_CLASS, VARIANT_CLASS[variant], SIZE_CLASS[size], className)}
      {...rest}
    >
      {icon}
      {children}
    </button>
  );
};
