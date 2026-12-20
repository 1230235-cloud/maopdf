-- ============================================================================
-- maopdf — Phase 5 Migration: Sagas (Series) & Admin Catalog Management
-- Admin email enforced server-side: jr.lister.2005@gmail.com
-- ============================================================================

alter table public.books
  add column if not exists series_name text,
  add column if not exists series_index double precision
    check (series_index is null or series_index >= 0),
  add column if not exists manual_override boolean not null default false;

create index if not exists idx_books_series
  on public.books (series_name, series_index);

-- Allow authenticated UPDATE on books ONLY when RLS verifies the admin email
grant update on table public.books to authenticated;

drop policy if exists "Admin can update books" on public.books;
create policy "Admin can update books"
  on public.books
  for update
  to authenticated
  using (lower(coalesce(auth.jwt() ->> 'email', '')) = 'jr.lister.2005@gmail.com')
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = 'jr.lister.2005@gmail.com');

-- Secure RPC for in-app admin editing of saga name, volume number, and genre
create or replace function public.admin_update_book_saga(
  p_book_id uuid,
  p_series_name text default null,
  p_series_index double precision default null,
  p_genre text default null
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_caller_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
begin
  if auth.uid() is null or v_caller_email <> 'jr.lister.2005@gmail.com' then
    raise exception 'Admin privileges required';
  end if;

  if p_series_index is not null and p_series_index < 0 then
    raise exception 'series_index must be non-negative';
  end if;

  update public.books
  set
    series_name = nullif(btrim(coalesce(p_series_name, '')), ''),
    series_index = case
      when nullif(btrim(coalesce(p_series_name, '')), '') is null then null
      else p_series_index
    end,
    genre = coalesce(nullif(btrim(coalesce(p_genre, '')), ''), genre),
    manual_override = true,
    needs_review = false,
    updated_at = now()
  where id = p_book_id;
end;
$$;

grant execute on function public.admin_update_book_saga(uuid, text, double precision, text) to authenticated;
