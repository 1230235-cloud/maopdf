-- ============================================================================
-- maopdf — Phase 6 Migration: Admin Registered Accounts Directory
-- Note: User passwords in auth.users are one-way bcrypt hashes and are never
-- stored or exposed in plaintext. Admins can view account metadata & trigger
-- official password reset emails.
-- ============================================================================

create or replace function public.admin_list_accounts()
returns table (
  user_id uuid,
  email text,
  created_at timestamptz,
  last_sign_in_at timestamptz,
  email_confirmed boolean,
  current_streak integer,
  longest_streak integer,
  books_reading integer,
  books_finished integer
)
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_caller_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
begin
  if auth.uid() is null or v_caller_email <> 'jr.lister.2005@gmail.com' then
    raise exception 'Admin privileges required';
  end if;

  return query
  select
    u.id::uuid as user_id,
    coalesce(u.email, '')::text as email,
    u.created_at::timestamptz as created_at,
    u.last_sign_in_at::timestamptz as last_sign_in_at,
    (u.email_confirmed_at is not null)::boolean as email_confirmed,
    coalesce(s.current_streak, 0)::integer as current_streak,
    coalesce(s.longest_streak, 0)::integer as longest_streak,
    count(rp.book_id) filter (where rp.status = 'reading')::integer as books_reading,
    count(rp.book_id) filter (where rp.status = 'finished')::integer as books_finished
  from auth.users u
  left join public.user_streaks s on s.user_id = u.id
  left join public.reading_progress rp on rp.user_id = u.id
  group by
    u.id,
    u.email,
    u.created_at,
    u.last_sign_in_at,
    u.email_confirmed_at,
    s.current_streak,
    s.longest_streak
  order by u.created_at desc;
end;
$$;

grant execute on function public.admin_list_accounts() to authenticated;
