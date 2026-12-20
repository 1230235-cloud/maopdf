-- ============================================================================
-- Interactive Bookshelf PDF Reader — Phase 1 Initial Schema
-- Target: Supabase (PostgreSQL 15+)
-- ============================================================================

create extension if not exists pgcrypto;

-- ----------------------------------------------------------------------------
-- Utility trigger: maintain updated_at automatically
-- ----------------------------------------------------------------------------
create or replace function public.set_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

-- ----------------------------------------------------------------------------
-- 1. Catalog: books
-- Populated automatically by Google Apps Script via service_role.
-- Readable by all authenticated users.
-- ----------------------------------------------------------------------------
create table if not exists public.books (
  id uuid primary key default gen_random_uuid(),
  drive_file_id text not null unique,
  file_name text not null,
  title text not null,
  author text not null default 'Unknown Author',
  synopsis text,
  genre text not null default 'General',
  published_year integer,
  page_count integer check (page_count is null or page_count > 0),
  cover_url text,
  file_size_bytes bigint check (file_size_bytes is null or file_size_bytes >= 0),
  spine_style jsonb not null default '{}'::jsonb,
  metadata_source text not null default 'filename'
    check (metadata_source in ('google_books', 'open_library', 'filename', 'manual')),
  needs_review boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_books_title on public.books (title);
create index if not exists idx_books_genre on public.books (genre);

drop trigger if exists trg_books_updated_at on public.books;
create trigger trg_books_updated_at
before update on public.books
for each row execute function public.set_updated_at();

alter table public.books enable row level security;

drop policy if exists "Authenticated users can view books" on public.books;
create policy "Authenticated users can view books"
  on public.books
  for select
  to authenticated
  using (true);

-- Allow the Android PDF engine to backfill exact page_count once when missing
create or replace function public.report_book_page_count(
  p_book_id uuid,
  p_page_count integer
)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  if p_page_count is null or p_page_count <= 0 then
    return;
  end if;

  update public.books
  set page_count = p_page_count
  where id = p_book_id
    and (page_count is null or page_count <= 0);
end;
$$;

grant execute on function public.report_book_page_count(uuid, integer) to authenticated;

-- ----------------------------------------------------------------------------
-- 2. User Reading Progress (powers "Reading Now" shelf & cross-device resume)
-- ----------------------------------------------------------------------------
create table if not exists public.reading_progress (
  user_id uuid not null references auth.users(id) on delete cascade,
  book_id uuid not null references public.books(id) on delete cascade,
  current_page integer not null default 0 check (current_page >= 0),
  total_pages integer check (total_pages is null or total_pages > 0),
  status text not null default 'unread'
    check (status in ('unread', 'reading', 'finished')),
  last_read_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (user_id, book_id)
);

create index if not exists idx_reading_progress_user_status
  on public.reading_progress (user_id, status, last_read_at desc);

drop trigger if exists trg_reading_progress_updated_at on public.reading_progress;
create trigger trg_reading_progress_updated_at
before update on public.reading_progress
for each row execute function public.set_updated_at();

alter table public.reading_progress enable row level security;

drop policy if exists "Users manage own reading progress" on public.reading_progress;
create policy "Users manage own reading progress"
  on public.reading_progress
  for all
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- ----------------------------------------------------------------------------
-- 3. Page Bookmarks
-- ----------------------------------------------------------------------------
create table if not exists public.bookmarks (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  book_id uuid not null references public.books(id) on delete cascade,
  page_number integer not null check (page_number >= 0),
  label text,
  created_at timestamptz not null default now(),
  unique (user_id, book_id, page_number)
);

create index if not exists idx_bookmarks_user_book
  on public.bookmarks (user_id, book_id, page_number);

alter table public.bookmarks enable row level security;

drop policy if exists "Users manage own bookmarks" on public.bookmarks;
create policy "Users manage own bookmarks"
  on public.bookmarks
  for all
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- ----------------------------------------------------------------------------
-- 4. Unified Highlights (supports both digital text & scanned freehand strokes)
-- Coordinates inside geometry JSON are normalized [0.0 .. 1.0] relative to page
-- ----------------------------------------------------------------------------
create table if not exists public.highlights (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  book_id uuid not null references public.books(id) on delete cascade,
  page_number integer not null check (page_number >= 0),
  mode text not null check (mode in ('text', 'freehand')),
  color_hex text not null default '#FFEB3B',
  selected_text text,
  geometry jsonb not null,
  note text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists idx_highlights_user_book_page
  on public.highlights (user_id, book_id, page_number);

drop trigger if exists trg_highlights_updated_at on public.highlights;
create trigger trg_highlights_updated_at
before update on public.highlights
for each row execute function public.set_updated_at();

alter table public.highlights enable row level security;

drop policy if exists "Users manage own highlights" on public.highlights;
create policy "Users manage own highlights"
  on public.highlights
  for all
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- ----------------------------------------------------------------------------
-- 5. Silent Reading Streak Engine (internal 30-minute daily active threshold)
-- Raw minute/second tables are intentionally internal-only (no client SELECT).
-- ----------------------------------------------------------------------------
create table if not exists public.reading_activity_chunks (
  chunk_id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  book_id uuid references public.books(id) on delete set null,
  local_date date not null,
  active_seconds integer not null check (active_seconds > 0 and active_seconds <= 86400),
  created_at timestamptz not null default now()
);

create index if not exists idx_activity_chunks_user_date
  on public.reading_activity_chunks (user_id, local_date);

alter table public.reading_activity_chunks enable row level security;

create table if not exists public.daily_reading_internal (
  user_id uuid not null references auth.users(id) on delete cascade,
  local_date date not null,
  active_seconds integer not null default 0 check (active_seconds >= 0),
  updated_at timestamptz not null default now(),
  primary key (user_id, local_date)
);

alter table public.daily_reading_internal enable row level security;

create table if not exists public.user_streaks (
  user_id uuid primary key references auth.users(id) on delete cascade,
  current_streak integer not null default 0 check (current_streak >= 0),
  longest_streak integer not null default 0 check (longest_streak >= 0),
  last_qualified_date date,
  updated_at timestamptz not null default now()
);

alter table public.user_streaks enable row level security;

drop policy if exists "Users view own streak summary" on public.user_streaks;
create policy "Users view own streak summary"
  on public.user_streaks
  for select
  to authenticated
  using (auth.uid() = user_id);

-- Internal helper: recomputes streaks across all qualified days (>= 1800s)
-- Handles offline out-of-order syncs cleanly via gaps-and-islands grouping.
create or replace function public.recompute_user_streak_internal(p_user_id uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_threshold_seconds constant integer := 1800; -- Internal 30-minute rule
  v_longest integer := 0;
  v_latest_end date := null;
  v_latest_len integer := 0;
begin
  with qualified_days as (
    select
      local_date,
      local_date - (row_number() over (order by local_date))::integer as island_group
    from public.daily_reading_internal
    where user_id = p_user_id
      and active_seconds >= v_threshold_seconds
  ),
  islands as (
    select
      max(local_date) as end_date,
      count(*)::integer as streak_len
    from qualified_days
    group by island_group
  )
  select
    coalesce(max(streak_len), 0),
    max(end_date)
  into v_longest, v_latest_end
  from islands;

  if v_latest_end is not null then
    with qualified_days as (
      select
        local_date,
        local_date - (row_number() over (order by local_date))::integer as island_group
      from public.daily_reading_internal
      where user_id = p_user_id
        and active_seconds >= v_threshold_seconds
    ),
    islands as (
      select
        max(local_date) as end_date,
        count(*)::integer as streak_len
      from qualified_days
      group by island_group
    )
    select streak_len
    into v_latest_len
    from islands
    where end_date = v_latest_end
    limit 1;
  end if;

  insert into public.user_streaks (
    user_id,
    current_streak,
    longest_streak,
    last_qualified_date,
    updated_at
  )
  values (
    p_user_id,
    coalesce(v_latest_len, 0),
    coalesce(v_longest, 0),
    v_latest_end,
    now()
  )
  on conflict (user_id) do update
  set
    current_streak = excluded.current_streak,
    longest_streak = greatest(public.user_streaks.longest_streak, excluded.longest_streak),
    last_qualified_date = excluded.last_qualified_date,
    updated_at = now();
end;
$$;

revoke all on function public.recompute_user_streak_internal(uuid) from public, anon, authenticated;

-- Public RPC called by Android sync worker with idempotent chunk_id
create or replace function public.record_reading_activity(
  p_chunk_id uuid,
  p_book_id uuid,
  p_local_date date,
  p_active_seconds integer,
  p_client_today date default current_date
)
returns table (
  current_streak integer,
  longest_streak integer,
  completed_today boolean
)
language plpgsql
security definer
set search_path = public
as $$
declare
  v_user_id uuid := auth.uid();
  v_inserted integer := 0;
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;

  if p_active_seconds is null or p_active_seconds <= 0 or p_active_seconds > 86400 then
    raise exception 'active_seconds must be between 1 and 86400';
  end if;

  insert into public.reading_activity_chunks (
    chunk_id,
    user_id,
    book_id,
    local_date,
    active_seconds
  )
  values (
    p_chunk_id,
    v_user_id,
    p_book_id,
    p_local_date,
    p_active_seconds
  )
  on conflict (chunk_id) do nothing;

  get diagnostics v_inserted = row_count;

  if v_inserted > 0 then
    insert into public.daily_reading_internal (
      user_id,
      local_date,
      active_seconds,
      updated_at
    )
    values (
      v_user_id,
      p_local_date,
      p_active_seconds,
      now()
    )
    on conflict (user_id, local_date) do update
    set
      active_seconds = least(86400, public.daily_reading_internal.active_seconds + excluded.active_seconds),
      updated_at = now();

    perform public.recompute_user_streak_internal(v_user_id);
  end if;

  return query
  select * from public.get_user_streak(p_client_today);
end;
$$;

grant execute on function public.record_reading_activity(uuid, uuid, date, integer, date) to authenticated;

-- Public RPC to read effective streak without exposing the 30-minute threshold
create or replace function public.get_user_streak(
  p_client_today date default current_date
)
returns table (
  current_streak integer,
  longest_streak integer,
  completed_today boolean
)
language plpgsql
security definer
set search_path = public
as $$
declare
  v_user_id uuid := auth.uid();
  v_curr integer := 0;
  v_long integer := 0;
  v_last date := null;
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;

  select s.current_streak, s.longest_streak, s.last_qualified_date
  into v_curr, v_long, v_last
  from public.user_streaks s
  where s.user_id = v_user_id;

  if v_last is null or v_last < (p_client_today - 1) then
    v_curr := 0;
  end if;

  return query
  select
    coalesce(v_curr, 0),
    coalesce(v_long, 0),
    (v_last is not null and v_last = p_client_today);
end;
$$;

grant execute on function public.get_user_streak(date) to authenticated;

-- ----------------------------------------------------------------------------
-- 6. Explicit Role Grants (required when default schema privileges are strict)
-- RLS policies still enforce per-row ownership on top of table privileges.
-- ----------------------------------------------------------------------------
grant usage on schema public to anon, authenticated, service_role;

grant all on table
  public.books,
  public.reading_progress,
  public.bookmarks,
  public.highlights,
  public.reading_activity_chunks,
  public.daily_reading_internal,
  public.user_streaks
to service_role;

grant select on table public.books to authenticated;
grant select, insert, update, delete on table public.reading_progress to authenticated;
grant select, insert, update, delete on table public.bookmarks to authenticated;
grant select, insert, update, delete on table public.highlights to authenticated;
grant select on table public.user_streaks to authenticated;

