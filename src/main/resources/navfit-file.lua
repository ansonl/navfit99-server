-- Every operation checks the live session and file ACL in this Redis execution.
local file, session = KEYS[1], KEYS[2]
local op, actor, id, payload, original = ARGV[1], ARGV[2], ARGV[3], ARGV[4], ARGV[5]
local ttl = 604800
if actor ~= '' and redis.call('HGET',session,'dodId') ~= actor then return {401} end

if op == 'create' then
    if redis.call('EXISTS',file) ~= 0 then return {409} end
    if actor == '' then
        redis.call('HSET',file,'visibility','public','data',payload)
    else
        redis.call('HSET',file,'visibility','private','data',payload,'editor:'..actor,'1')
        redis.call('SADD','editor:'..actor..':files',id)
    end
    redis.call('EXPIRE',file,ttl)
    return {200}
end

local visibility = redis.call('HGET',file,'visibility')
if not visibility or redis.call('HEXISTS',file,'data') == 0 then return {404} end
if visibility == 'private' then
    if actor == '' then return {401} end
    if redis.call('HEXISTS',file,'editor:'..actor) == 0 then return {403} end
elseif visibility ~= 'public' then
    return {404}
end

if op == 'read' then return {200,redis.call('HGET',file,'data')} end
if op == 'save' then
    if redis.call('HGET',file,'data') ~= original then return {409} end
    redis.call('HSET',file,'data',payload)
    redis.call('EXPIRE',file,ttl)
    return {200}
end

if op == 'removeEditor' then
    if visibility ~= 'private' then return {409} end
    redis.call('HDEL',file,'editor:'..payload)
    redis.call('SREM','editor:'..payload..':files',id)
    for _,field in ipairs(redis.call('HKEYS',file)) do
        if string.sub(field,1,7) == 'editor:' then return {200} end
    end
elseif op == 'delete' then
    for _,field in ipairs(redis.call('HKEYS',file)) do
        if string.sub(field,1,7) == 'editor:' then
            redis.call('SREM',field..':files',id)
        end
    end
else
    return {400}
end
redis.call('DEL',file)
return {200}
