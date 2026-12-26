import type { WidgetProps } from './kit/host';

/** What the widget needs, read only with `records`. */
export async function load() {
  return {};
}

export function Widget({ size }: WidgetProps<typeof load>) {
  return (
    <div className="widget" role="img" aria-label="Nothing saved yet">
      <div className="widget-part">
        <div className="widget-label">Saved</div>
        <div className="widget-words">Nothing yet</div>
      </div>
      {size === 'wide' && (
        <div className="widget-part widget-more">
          <div className="widget-label">Next</div>
          <div className="widget-line">It starts in the app</div>
        </div>
      )}
    </div>
  );
}
