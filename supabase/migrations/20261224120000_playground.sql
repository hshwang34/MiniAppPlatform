-- The apps of the Playground, and the search for one that is like a wish. The rules for a card are in
-- builder/src/playground/card.ts. The tests run this same file: builder/test/playground.test.ts.
create schema if not exists extensions;
create extension if not exists vector with schema extensions;

create table public.apps (
  id text primary key,
  name text not null,
  author text not null,
  state text not null default 'waiting' check (state in ('waiting', 'listed', 'hidden')),
  may_remix boolean not null,
  created_at timestamptz not null default now()
);

create table public.versions (
  app_id text not null references public.apps on delete cascade,
  number integer not null check (number > 0),
  manifest jsonb not null,
  statements jsonb not null,
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now(),
  primary key (app_id, number)
);

create table public.cards (
  app_id text primary key references public.apps on delete cascade,
  -- Only cards of the same form and the same embedding model can be compared.
  form integer not null,
  model text not null,
  purpose text not null,
  action text not null,
  keeps text not null,
  words text not null,
  about text not null,
  moment text not null,
  feel text not null,
  -- Without a fixed size, so that another model needs no new table. An index would need one.
  embedding extensions.vector not null,
  found_by tsvector not null generated always as (to_tsvector('english', purpose || ' ' || action || ' ' || keeps || ' ' || words)) stored
);

-- Nobody but our own server can use any of this. The key inside an app belongs to anon or authenticated.
alter table public.apps enable row level security;
alter table public.versions enable row level security;
alter table public.cards enable row level security;
revoke all on public.apps, public.versions, public.cards from public, anon, authenticated;
grant select, insert, update, delete on public.apps, public.versions, public.cards to service_role;

-- Saves an app, its version and its card together, or nothing at all.
create function public.submit_app(entry jsonb) returns void
language plpgsql set search_path = pg_catalog, public, extensions, pg_temp as $$
declare
  app_id text := entry->>'id';
  known public.apps;
  newest integer;
begin
  insert into public.apps (id, name, author, state, may_remix)
    values (app_id, entry->>'name', entry->>'author', entry->>'state', (entry->>'mayRemix')::boolean)
    on conflict (id) do nothing;
  -- Locked, so that two versions sent at once can't both pass the check below.
  select * into known from public.apps where id = app_id for update;
  if known.author <> entry->>'author' then
    raise exception 'The app % belongs to someone else.', app_id;
  end if;
  select max(number) into newest from public.versions v where v.app_id = submit_app.entry->>'id';
  if (entry->>'version')::integer <= newest then
    raise exception 'The Playground has version % of this app. Send version % or later.', newest, newest + 1;
  end if;
  update public.apps set name = entry->>'name', state = entry->>'state', may_remix = (entry->>'mayRemix')::boolean where id = app_id;
  insert into public.versions (app_id, number, manifest, statements, sha256)
    values (app_id, (entry->>'version')::integer, entry->'manifest', entry->'statements', entry->>'sha256');
  delete from public.cards c where c.app_id = submit_app.entry->>'id';
  insert into public.cards (app_id, form, model, purpose, action, keeps, words, about, moment, feel, embedding)
    values (app_id, (entry->>'form')::integer, entry->>'model', entry->>'purpose', entry->>'action', entry->>'keeps', entry->>'words',
      entry->>'about', entry->>'moment', entry->>'feel', (entry->>'embedding')::extensions.vector);
end $$;

-- The listed apps that are closest to a wish. `said` is the text of the wish, and never the person's own words.
-- Two searches each make a ranking, and the ranks are added up. The sum gives only the order: something is always first.
-- So `least` is about the closeness of the embeddings, from -1 to 1, and drops everything that isn't really alike.
create function public.similar_apps(said text, wish extensions.vector, model text, form integer, least_close double precision, most integer)
returns table (id text, name text, author text, may_remix boolean, purpose text, action text, keeps text, about text, moment text, feel text, statements jsonb, closeness double precision)
language sql stable set search_path = pg_catalog, public, extensions, pg_temp as $$
  with listed as (
    select c.*, a.name, a.author, a.may_remix, 1 - (c.embedding <=> wish) as closeness
    from public.cards c join public.apps a on a.id = c.app_id
    where a.state = 'listed' and c.model = similar_apps.model and c.form = similar_apps.form
  ), asked as (
    select unnest(tsvector_to_array(to_tsvector('english', left(said, 2000)))) as word
  ), rare as (
    -- A word that few cards have says more than one that many have.
    select word, ln(1 + (select count(*) from listed)::double precision / count(*)) as worth
    from asked join listed on listed.found_by @@ quote_literal(word)::tsquery group by word
  ), by_words as (
    select l.app_id, rank() over (order by sum(r.worth) desc) as place
    from listed l join rare r on l.found_by @@ quote_literal(r.word)::tsquery group by l.app_id
  ), by_meaning as (
    select app_id, rank() over (order by closeness desc) as place from listed
  )
  select l.app_id, l.name, l.author, l.may_remix, l.purpose, l.action, l.keeps, l.about, l.moment, l.feel,
    (select v.statements from public.versions v where v.app_id = l.app_id order by v.number desc limit 1), l.closeness
  from listed l join by_meaning m using (app_id) left join by_words w using (app_id)
  where l.closeness >= least_close
  -- 60 is the usual number for adding up ranks. It keeps the first places from counting too much.
  order by 1.0 / (60 + m.place) + coalesce(1.0 / (60 + w.place), 0) desc, l.closeness desc, l.app_id
  limit least(most, 20)
$$;

revoke all on function public.submit_app(jsonb), public.similar_apps(text, extensions.vector, text, integer, double precision, integer) from public, anon, authenticated;
grant execute on function public.submit_app(jsonb), public.similar_apps(text, extensions.vector, text, integer, double precision, integer) to service_role;
