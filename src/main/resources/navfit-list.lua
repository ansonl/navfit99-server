local session, index = KEYS[1], KEYS[2]
local proof, editor = ARGV[1], ARGV[2]
if redis.call('GET', session) ~= proof then return {401} end

local result = {200}
local links = redis.call('HGETALL', index)
for i = 1, #links, 2 do
    local locator, wrapped = links[i], links[i + 1]
    local file = 'file:'..locator
    if redis.call('HGET', file, 'visibility') == 'private'
        and redis.call('HEXISTS', file, 'editor:'..editor) == 1 and redis.call('HEXISTS', file, 'data') == 1 then
        table.insert(result, locator)
        table.insert(result, wrapped)
    else
        redis.call('HDEL', index, locator)
    end
end
return result
