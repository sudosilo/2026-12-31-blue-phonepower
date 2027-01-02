-- Phone Power v3: master control. One page pushes simple actions to every app phone.
-- The phones run them at their next check in. Only Blue's own fleet, reached only through these functions.

create table public.phonepower_actions (
  id bigserial primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  target uuid references public.phonepower_devices(id) on delete cascade, -- null means every phone in the fleet
  action text not null,
  param text,
  created timestamptz not null default now()
);
create index phonepower_actions_user on public.phonepower_actions(user_id, id);
alter table public.phonepower_actions enable row level security;
revoke all on public.phonepower_actions from anon, authenticated;
revoke all on sequence public.phonepower_actions_id_seq from anon, authenticated;

-- The controls the page is allowed to send. Anything else is refused.
create function public.phonepower_ok_action(a text) returns boolean language sql immutable set search_path = '' as $$
  select a in ('torch_on','torch_off','vol_up','vol_down','mute','unmute','media_play','media_next','media_prev',
               'vibrate','ring','lock','wake','camera_back','camera_front','rec_start','rec_stop','open')
$$;

-- The page pushes an action. p_id null sends it to every phone in the fleet.
create function public.phonepower_act(p_do text, p_param text default null, p_id uuid default null) returns bigint
language plpgsql security definer set search_path = '' as $$
declare me uuid := public.phonepower_me(); new_id bigint;
begin
  if not public.phonepower_ok_action(p_do) then raise exception 'No such control.' using errcode = 'PT400'; end if;
  if p_id is not null and not exists (select 1 from public.phonepower_devices where id = p_id and user_id = me) then
    raise exception 'That phone is not in this fleet.' using errcode = 'PT404'; end if;
  delete from public.phonepower_actions where user_id = me and created < now() - interval '10 minutes';
  insert into public.phonepower_actions(user_id, target, action, param)
  values (me, p_id, p_do, nullif(left(regexp_replace(coalesce(p_param,''), '[[:cntrl:]]', '', 'g'), 200), ''))
  returning id into new_id;
  return new_id;
end $$;

-- Replaces v2 report: same as before, plus it hands back any actions this phone has not done yet.
-- The phone sends the id of the last action it ran; it gets everything newer aimed at it or at all phones.
create or replace function public.phonepower_report(p_token text, p jsonb) returns jsonb language plpgsql security definer set search_path = '' as $$
declare dev record; acts jsonb; since bigint := coalesce((p->>'since')::bigint, 0);
  cpu double precision := public.phonepower_num(p, 'cpu', 1e11); gpu double precision := public.phonepower_num(p, 'gpu', 1e13);
begin
  if length(p::text) > 4000 then raise exception 'Too big.' using errcode = 'PT400'; end if;
  update public.phonepower_devices set seen = now(), busy = coalesce(p ->> 'busy' = 'true', false),
    source = case when p ->> 'source' = 'app' then 'app' else 'page' end,
    battery = public.phonepower_num(p, 'battery', 100.5)::real, charging = (p ->> 'charging' = 'true'),
    temp = public.phonepower_num(p, 'temp', 150)::real,
    battery_wh = public.phonepower_num(p, 'battery_wh', 200)::real,
    note = nullif(left(public.phonepower_clean(p ->> 'note'), 24), ''),
    speed = coalesce(cpu, speed), gpu_speed = coalesce(gpu, gpu_speed),
    measured_at = case when cpu is null and gpu is null then measured_at else now() end,
    cores = coalesce(public.phonepower_num(p, 'cores', 257)::int, cores),
    cpu_hz = coalesce(public.phonepower_num(p, 'cpu_hz', 1e13), cpu_hz),
    gpu_hz = coalesce(public.phonepower_num(p, 'gpu_hz', 1e11), gpu_hz),
    cpu_name = coalesce(nullif(left(regexp_replace(p ->> 'cpu_name', '[[:cntrl:]]', '', 'g'), 80), ''), cpu_name),
    gpu_name = coalesce(nullif(left(regexp_replace(p ->> 'gpu_name', '[[:cntrl:]]', '', 'g'), 80), ''), gpu_name),
    model = coalesce(nullif(left(regexp_replace(p ->> 'model', '[[:cntrl:]]', '', 'g'), 60), ''), model)
  where token_hash = public.phonepower_hash(p_token) returning id, user_id, name, ask, paused into dev;
  if dev is null then raise exception 'This phone was removed from the fleet.' using errcode = 'PT401'; end if;
  -- actions aimed at this phone or at all phones, newer than the last one it ran, and no older than two minutes
  select coalesce(jsonb_agg(jsonb_build_object('id', a.id, 'action', a.action, 'param', a.param) order by a.id), '[]')
    into acts from public.phonepower_actions a
    where a.user_id = dev.user_id and a.id > since and a.created > now() - interval '2 minutes'
      and (a.target is null or a.target = dev.id);
  return jsonb_build_object('name', dev.name, 'ask', floor(extract(epoch from dev.ask) * 1000),
    'paused', dev.paused, 'actions', acts);
end $$;

revoke execute on function public.phonepower_ok_action(text) from public, anon, authenticated;
revoke execute on function public.phonepower_act(text, text, uuid) from public, anon;
