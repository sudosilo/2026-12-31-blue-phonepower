create role anon; create role authenticated; create schema auth; create schema extensions; create extension pgcrypto schema extensions;
create table auth.users(id uuid primary key default gen_random_uuid(), email text unique, pw text);
create function auth.uid() returns uuid language sql stable as $fn$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $fn$;
grant usage on schema auth,public,extensions to anon,authenticated;
alter default privileges in schema public grant all on tables to anon,authenticated;
alter default privileges in schema public grant all on sequences to anon,authenticated;
alter default privileges in schema public grant execute on functions to anon,authenticated;
