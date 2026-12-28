import type { WidgetProps } from './kit/host';
import { chosenPlace } from './runs';

export const world = 'a road to run';

export async function load() {
  return { place: await chosenPlace() };
}

const degrees = (value: number, plus: string, minus: string) => `${Math.abs(value).toFixed(1)}° ${value < 0 ? minus : plus}`;

export function Widget({ data, size }: WidgetProps<typeof load>) {
  const place = data.place?.data;
  const around = place ? [place.region, place.country].filter(Boolean).join(', ') : '';
  return (
    <div className="widget" role="img" aria-label={place ? `You run in ${[place.name, around].filter(Boolean).join(', ')}` : 'No place to run chosen yet'}>
      <div className="widget-part">
        <div className="widget-label">Run in</div>
        <div className="widget-words">{place ? place.name : 'No place yet'}</div>
        {around && <div className="widget-line">{around}</div>}
      </div>
      {size === 'wide' && (
        <div className="widget-part widget-more">
          <div className="widget-label">Map</div>
          <div className="widget-line">{place ? degrees(place.latitude, 'N', 'S') : 'Search a place'}</div>
          {place && <div className="widget-line">{degrees(place.longitude, 'E', 'W')}</div>}
        </div>
      )}
    </div>
  );
}
