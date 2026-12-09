local actor = ARGV[1]
if redis.call('HGET',KEYS[1],'dodId') ~= actor then return {401} end
local result = {200}
for _,id in ipairs(redis.call('SMEMBERS',KEYS[2])) do
    local file = 'file:'..id
    if redis.call('HGET',file,'visibility') == 'private'
        and redis.call('HEXISTS',file,'editor:'..actor) == 1 and redis.call('HEXISTS',file,'data') == 1 then
        table.insert(result,id)
    else
        redis.call('SREM',KEYS[2],id)
    end
end
return result
