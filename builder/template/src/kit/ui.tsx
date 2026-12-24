// Basic controls that already meet the size, contrast and label checks.
import { useId, type ButtonHTMLAttributes, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from 'react';

const control = 'min-h-14 w-full rounded-app border border-control bg-sheet px-4 text-base text-ink';

export function Page({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <main className="mx-auto flex max-w-xl flex-col gap-4 p-4">
      <header className="flex min-h-12 flex-wrap items-center justify-between gap-2">
        <h1 className="text-[1.75rem] leading-tight font-[560] tracking-[-0.02em]">{title}</h1>
        {action}
      </header>
      {children}
    </main>
  );
}

const looks = {
  main: 'bg-accent text-on-accent',
  quiet: 'border border-control bg-sheet text-ink',
  danger: 'border border-danger bg-sheet text-danger',
};

export function Button({ look = 'main', className = '', type = 'button', ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { look?: keyof typeof looks }) {
  return (
    <button
      type={type}
      className={`inline-flex min-h-14 min-w-14 items-center justify-center gap-2 rounded-app px-4 text-base font-semibold disabled:opacity-60 ${looks[look]} ${className}`}
      {...rest}
    />
  );
}

export function IconButton({ label, children, ...rest }: { label: string } & ButtonHTMLAttributes<HTMLButtonElement>) {
  return <Button look="quiet" aria-label={label} className="px-0" {...rest}>{children}</Button>;
}

export function TextField({ label, ...rest }: { label: string } & InputHTMLAttributes<HTMLInputElement>) {
  const id = useId();
  return <div className="flex flex-col gap-1"><label htmlFor={id}>{label}</label><input id={id} className={control} {...rest} /></div>;
}

export function TextArea({ label, ...rest }: { label: string } & TextareaHTMLAttributes<HTMLTextAreaElement>) {
  const id = useId();
  return <div className="flex flex-col gap-1"><label htmlFor={id}>{label}</label><textarea id={id} rows={3} className={`${control} py-2`} {...rest} /></div>;
}

export function Select({ label, options, value, onChange }: {
  label: string; options: { value: string; label: string }[]; value: string; onChange: (value: string) => void;
}) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id}>{label}</label>
      <select id={id} className={control} value={value} onChange={(e) => onChange(e.target.value)}>
        {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
      </select>
    </div>
  );
}

/**
 * A day shown in the app's own words, such as "Today, 24 Dec". The phone's own date field lies over the words,
 * see-through as a whole, so a tap opens the phone's picker. Never style the inside of a date field instead.
 * `className` replaces the look of the box that shows the words.
 */
export function DayField({ label, value, onChange, shown, className = control, ...rest }: {
  label: string; value: string; onChange: (day: string) => void; shown: ReactNode; className?: string;
} & Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'value' | 'onChange' | 'className' | 'style'>) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id}>{label}</label>
      <div className={`day-field ${className}`} style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
        <span aria-hidden="true">{shown}</span>
        <input
          id={id} type="date" value={value} onChange={(e) => onChange(e.target.value)}
          onClick={(e) => { try { e.currentTarget.showPicker(); } catch { /* The phone opens its picker by itself. */ } }}
          style={{ position: 'absolute', inset: 0, width: '100%', height: '100%', minHeight: 0, margin: 0, padding: 0, border: 0, opacity: 0 }}
          {...rest}
        />
      </div>
    </div>
  );
}

export function Card({ children }: { children: ReactNode }) {
  return <section className="flex flex-col gap-3 rounded-card bg-sheet p-4">{children}</section>;
}

export function Notice({ children }: { children: ReactNode }) {
  return <p role="alert" className="text-danger">{children}</p>;
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="py-6 text-center text-ink-soft">{children}</p>;
}
