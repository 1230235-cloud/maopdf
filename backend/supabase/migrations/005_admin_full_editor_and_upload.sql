-- ============================================================================
-- maopdf — Phase 8 Migration: Full Admin Book Editor & Direct PDF Registration
-- Admin email enforced server-side: jr.lister.2005@gmail.com
-- ============================================================================

grant insert, update on table public.books to authenticated;

drop policy if exists "Admin can insert books" on public.books;
create policy "Admin can insert books"
  on public.books
  for insert
  to authenticated
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = 'jr.lister.2005@gmail.com');

-- 1. Full metadata update RPC for existing books
create or replace function public.admin_update_book_full(
  p_book_id uuid,
  p_title text,
  p_author text,
  p_synopsis text default null,
  p_genre text default 'General',
  p_published_year integer default null,
  p_page_count integer default null,
  p_cover_url text default null,
  p_series_name text default null,
  p_series_index double precision default null,
  p_spine_texture text default 'leather',
  p_spine_base_color_hex text default '#4A1C1C',
  p_spine_foil_color_hex text default '#D4AF37'
)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_caller_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
  v_clean_series text := nullif(btrim(coalesce(p_series_name, '')), '');
  v_clean_title text := nullif(btrim(coalesce(p_title, '')), '');
  v_clean_author text := coalesce(nullif(btrim(coalesce(p_author, '')), ''), 'Unknown Author');
  v_clean_genre text := coalesce(nullif(btrim(coalesce(p_genre, '')), ''), 'General');
begin
  if auth.uid() is null or v_caller_email <> 'jr.lister.2005@gmail.com' then
    raise exception 'Admin privileges required';
  end if;

  if v_clean_title is null then
    raise exception 'Book title cannot be empty';
  end if;

  update public.books
  set
    title = v_clean_title,
    author = v_clean_author,
    synopsis = nullif(btrim(coalesce(p_synopsis, '')), ''),
    genre = v_clean_genre,
    published_year = case when p_published_year is not null and p_published_year > 0 then p_published_year else null end,
    page_count = case when p_page_count is not null and p_page_count > 0 then p_page_count else page_count end,
    cover_url = nullif(btrim(coalesce(p_cover_url, '')), ''),
    series_name = v_clean_series,
    series_index = case when v_clean_series is null then null else p_series_index end,
    spine_style = coalesce(spine_style, '{}'::jsonb) || jsonb_build_object(
      'texture', coalesce(nullif(btrim(p_spine_texture), ''), 'leather'),
      'base_color_hex', coalesce(nullif(btrim(p_spine_base_color_hex), ''), '#4A1C1C'),
      'foil_color_hex', coalesce(nullif(btrim(p_spine_foil_color_hex), ''), '#D4AF37')
    ),
    metadata_source = 'manual',
    manual_override = true,
    needs_review = false,
    updated_at = now()
  where id = p_book_id;
end;
$$;

grant execute on function public.admin_update_book_full(
  uuid, text, text, text, text, integer, integer, text, text, double precision, text, text, text
) to authenticated;

-- 2. Register a newly uploaded PDF file immediately from the Admin Android app
create or replace function public.admin_register_uploaded_book(
  p_drive_file_id text,
  p_file_name text,
  p_file_size_bytes bigint,
  p_title text,
  p_author text,
  p_synopsis text default null,
  p_genre text default 'General',
  p_published_year integer default null,
  p_page_count integer default null,
  p_cover_url text default null,
  p_series_name text default null,
  p_series_index double precision default null,
  p_spine_texture text default 'leather',
  p_spine_base_color_hex text default '#4A1C1C',
  p_spine_foil_color_hex text default '#D4AF37'
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  v_caller_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
  v_clean_series text := nullif(btrim(coalesce(p_series_name, '')), '');
  v_clean_title text := coalesce(nullif(btrim(coalesce(p_title, '')), ''), 'Untitled Book');
  v_clean_author text := coalesce(nullif(btrim(coalesce(p_author, '')), ''), 'Unknown Author');
  v_clean_genre text := coalesce(nullif(btrim(coalesce(p_genre, '')), ''), 'General');
  v_book_id uuid;
begin
  if auth.uid() is null or v_caller_email <> 'jr.lister.2005@gmail.com' then
    raise exception 'Admin privileges required';
  end if;

  if nullif(btrim(coalesce(p_drive_file_id, '')), '') is null then
    raise exception 'drive_file_id is required';
  end if;

  insert into public.books (
    drive_file_id,
    file_name,
    file_size_bytes,
    title,
    author,
    synopsis,
    genre,
    published_year,
    page_count,
    cover_url,
    series_name,
    series_index,
    spine_style,
    metadata_source,
    manual_override,
    needs_review
  )
  values (
    btrim(p_drive_file_id),
    coalesce(nullif(btrim(p_file_name), ''), v_clean_title || '.pdf'),
    p_file_size_bytes,
    v_clean_title,
    v_clean_author,
    nullif(btrim(coalesce(p_synopsis, '')), ''),
    v_clean_genre,
    case when p_published_year is not null and p_published_year > 0 then p_published_year else null end,
    case when p_page_count is not null and p_page_count > 0 then p_page_count else null end,
    nullif(btrim(coalesce(p_cover_url, '')), ''),
    v_clean_series,
    case when v_clean_series is null then null else p_series_index end,
    jsonb_build_object(
      'texture', coalesce(nullif(btrim(p_spine_texture), ''), 'leather'),
      'base_color_hex', coalesce(nullif(btrim(p_spine_base_color_hex), ''), '#4A1C1C'),
      'foil_color_hex', coalesce(nullif(btrim(p_spine_foil_color_hex), ''), '#D4AF37'),
      'band_style', 'classic_ribbed',
      'height_ratio', 0.98
    ),
    'manual',
    true,
    false
  )
  on conflict (drive_file_id) do update
  set
    title = excluded.title,
    author = excluded.author,
    synopsis = excluded.synopsis,
    genre = excluded.genre,
    published_year = excluded.published_year,
    page_count = coalesce(excluded.page_count, public.books.page_count),
    cover_url = excluded.cover_url,
    series_name = excluded.series_name,
    series_index = excluded.series_index,
    spine_style = excluded.spine_style,
    metadata_source = 'manual',
    manual_override = true,
    needs_review = false,
    updated_at = now()
  returning id into v_book_id;

  return v_book_id;
end;
$$;

grant execute on function public.admin_register_uploaded_book(
  text, text, bigint, text, text, text, text, integer, integer, text, text, double precision, text, text, text
) to authenticated;
