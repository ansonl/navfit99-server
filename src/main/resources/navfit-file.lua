-- A file mutation and its session, editor membership and index checks run atomically.
local file, session = KEYS[1], KEYS[2]
local op, proof, editor, locator, payload, original, wrapped = unpack(ARGV)
local retentionSeconds = 28 * 24 * 60 * 60
if editor ~= '' and redis.call('GET', session) ~= proof then return {401} end

local function renewRetention()
    redis.call('EXPIRE', file, retentionSeconds)
    -- Every editor must be able to recover the link for as long as the file exists.
    for _, field in ipairs(redis.call('HKEYS', file)) do
        if string.sub(field, 1, 7) == 'editor:' then
            redis.call('EXPIRE', field..':files', retentionSeconds)
        end
    end
end

if op == 'create' then
    if redis.call('EXISTS', file) ~= 0 then return {409} end
    if editor == '' then
        redis.call('HSET', file, 'visibility', 'public', 'data', payload)
    else
        local index = 'editor:'..editor..':files'
        redis.call('HSET', file, 'visibility', 'private', 'data', payload, 'editor:'..editor, '1')
        redis.call('HSET', index, locator, wrapped)
    end
    renewRetention()
    return {200}
end

local visibility = redis.call('HGET', file, 'visibility')
if not visibility or redis.call('HEXISTS', file, 'data') == 0 then return {404} end
if visibility == 'private' then
    if editor == '' then return {401} end
    if redis.call('HEXISTS', file, 'editor:'..editor) == 0 then return {403} end
elseif visibility ~= 'public' then
    return {404}
end

if op == 'read' then return {200, redis.call('HGET', file, 'data')} end
if op == 'save' then
    if redis.call('HGET', file, 'data') ~= original then return {409} end
    redis.call('HSET', file, 'data', payload)
    renewRetention()
    return {200}
end
if op == 'renewRetention' then
    renewRetention()
    return {200}
end

if op == 'removeEditor' then
    if visibility ~= 'private' then return {409} end
    redis.call('HDEL', file, 'editor:'..payload)
    redis.call('HDEL', 'editor:'..payload..':files', locator)
    for _, field in ipairs(redis.call('HKEYS', file)) do
        if string.sub(field, 1, 7) == 'editor:' then return {200} end
    end
elseif op == 'delete' then
    for _, field in ipairs(redis.call('HKEYS', file)) do
        if string.sub(field, 1, 7) == 'editor:' then redis.call('HDEL', field..':files', locator) end
    end
else
    return {400}
end
redis.call('DEL', file)
return {200}
