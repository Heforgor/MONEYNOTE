param([ValidateRange(1024,65535)][int]$Port=8765)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$origin="http://127.0.0.1:$Port"
$utf8=[Text.Encoding]::UTF8
$files=@{
 '/'=@('app/src/main/assets/pc/index.html','text/html; charset=utf-8')
 '/app.js'=@('app/src/main/assets/pc/app.js','text/javascript; charset=utf-8')
 '/style.css'=@('app/src/main/assets/pc/style.css','text/css; charset=utf-8')
 '/pretendard.ttf'=@('app/src/main/res/font/pretendard_regular.ttf','font/ttf')
}
$today=(Get-Date).Date
$month=$today.AddDays(1-$today.Day)
$categories=@(
 @{id='salary';name='예시 급여';kind='INCOME';icon='💼';active=$true}
 @{id='bonus';name='예시 부수입';kind='INCOME';icon='🎁';active=$true}
 @{id='food';name='예시 식비';kind='EXPENSE';icon='🍚';active=$true}
 @{id='cafe';name='예시 카페';kind='EXPENSE';icon='☕';active=$true}
 @{id='bus';name='예시 교통';kind='EXPENSE';icon='🚌';active=$true}
)
$groups=@(@{id='cash';name='예시 현금';kind='CASH'},@{id='bank';name='예시 은행';kind='BANK'})
$assets=@{
 wallet=@{id='wallet';name='예시 지갑';groupId='cash';kind='CASH';base=120000;active=$true;include=$true;deleted=$false;stamp='sample'}
 account=@{id='account';name='예시 통장';groupId='bank';kind='BANK';base=320000;active=$true;include=$true;deleted=$false;stamp='sample'}
}
$budgets=@{sample=@{id='sample';categoryId='food';amount='350000';stamp='sample'}}
$memos=@{sample=@{id='sample';day=$today.ToString('yyyy-MM-dd');title='연습용 메모';body='가상 데이터입니다.';color='MINT';pinned=$true;stamp='sample'}}
$tags=@(@{id='sample';name='예시 태그';active=$true})
$trades=@{}
$favorites=@{}
foreach($offset in 0..5){
 $date=$month.AddMonths(-$offset)
 foreach($i in 0..4){
  $category=$categories[$i]
  $id=[guid]::NewGuid().ToString()
  $trades[$id]=@{id=$id;day=$date.AddDays([Math]::Max(0,$i-1)).ToString('yyyy-MM-dd');time='12:30';kind=$category.kind
   categoryId=$category.id;assetId=@('account','wallet')[$i%2];destinationId=$null;title=$category.name
   amount=[string](@(2400000,150000,120000,18000,53000)[$i]-$offset*1100)
   memo='미리보기 예시';tagIds=@('sample');photoCount=0;feeAmount='';stamp='sample'}
  if($offset -eq 0 -and $i -eq 3){$favorites[$id]=$trades[$id]}
 }
}
function Totals($rows){
 $i=[long]0; $e=[long]0
 foreach($row in $rows){
  if($row.kind -eq 'INCOME'){$i+=[long]$row.amount}
  if($row.kind -eq 'EXPENSE'){$e+=[long]$row.amount}
 }
 @{income=[string]$i;expense=[string]$e;net=[string]($i-$e)}
}
function TradePage($out,$rows,$skip){
 $out.offset=[Math]::Min([int]$skip,[int]([Math]::Floor([Math]::Max(0,$rows.Count-1)/100)*100))
 $out.count=$rows.Count
 $out.trades=@($rows|Select-Object -Skip $out.offset -First 100)
 $out.days=@($rows|Group-Object { $_.day }|ForEach-Object { (Totals $_.Group)+@{key=$_.Name} })
}
function State($p){
 $date=[datetime]::ParseExact($p.month+'-01','yyyy-MM-dd',[Globalization.CultureInfo]::InvariantCulture)
 $all=@($trades.Values|Sort-Object { $_.day },{ $_.time } -Descending)
 $rows=@($all|Where-Object { $_.day.StartsWith($p.month) })
 $out=@{today=$today.ToString('yyyy-MM-dd');categories=$categories;groups=$groups;tags=$tags;assets=@($assets.Values);summary=(Totals $rows)}
 switch($p.view){
  'daily' { if($p.day){$rows=@($rows|Where-Object { $_.day -eq $p.day })};$out.summary=Totals $rows;TradePage $out $rows $p.offset }
  'search' {
   if($p.all -or $p.start -or $p.end){$rows=$all}
   $rows=@($rows|Where-Object {
    (!$p.query -or ($_.title+' '+$_.memo).IndexOf([string]$p.query,[StringComparison]::OrdinalIgnoreCase) -ge 0) -and
    (!$p.kind -or $_.kind -eq $p.kind) -and (!$p.category -or $_.categoryId -eq $p.category) -and
    (!$p.asset -or $p.asset -in $_.assetId,$_.destinationId) -and (!$p.tag -or $p.tag -in $_.tagIds) -and
    (!$p.start -or $_.day -ge $p.start) -and (!$p.end -or $_.day -le $p.end) -and
    (!$p.low -or [Math]::Abs([long]$_.amount) -ge [long]$p.low) -and (!$p.high -or [Math]::Abs([long]$_.amount) -le [long]$p.high)
   })
   $out.summary=Totals $rows; TradePage $out $rows $p.offset
  }
  'calendar' { $out.points=@($rows|Group-Object { $_.day }|ForEach-Object { (Totals $_.Group)+@{key=$_.Name} }) }
  'year' {
   $year=[string]$date.Year
   $out.summary=Totals @($all|Where-Object { $_.day.StartsWith($year) })
   $out.points=@(12..1|ForEach-Object {
    $key='{0}-{1:00}' -f $year,$_
    (Totals @($all|Where-Object { $_.day.StartsWith($key) }))+@{key=$key}
   })
  }
  'stats' {
   $first=$date.ToString('yyyy-MM-dd');$last=$date.AddMonths(1).AddDays(-1).ToString('yyyy-MM-dd')
   if($p.statsPeriod -eq 'YEAR'){$first="$($date.Year)-01-01";$last="$($date.Year)-12-31"}
   if($p.statsPeriod -eq 'CUSTOM'){$first=$p.statsStart;$last=$p.statsEnd}
   $rows=@($all|Where-Object { $_.day -ge $first -and $_.day -le $last -and $_.kind -ne 'TRANSFER' })
   $out.summary=Totals $rows
   $out.range=@{first=$first;last=$last}
   $out.series=@($all|Group-Object { $_.day.Substring(0,7) }|Sort-Object Name|ForEach-Object {
    $start=[datetime]::ParseExact($_.Name+'-01','yyyy-MM-dd',[Globalization.CultureInfo]::InvariantCulture)
    (Totals $_.Group)+@{label=$_.Name;first=$start.ToString('yyyy-MM-dd');last=$start.AddMonths(1).AddDays(-1).ToString('yyyy-MM-dd')}
   })
   $out.groupsByKind=@{}
   foreach($kind in 'INCOME','EXPENSE'){
    $items=@($rows|Where-Object { $_.kind -eq $kind }|Group-Object { $_.categoryId }|ForEach-Object {
     $key=$_.Name
     $category=$categories|Where-Object id -eq $key|Select-Object -First 1
     $amount=($_.Group|ForEach-Object { [long]$_.amount }|Measure-Object -Sum).Sum
     @{key="category:$key";name=$category.name;icon=$category.icon;amount=[string]$amount;percent=$null}
    })
    $total=($items|ForEach-Object { [long]$_.amount }|Measure-Object -Sum).Sum
    $pie=$total -gt 0 -and !($items|Where-Object { [long]$_.amount -lt 0 })
    if($pie){foreach($item in $items){$item.percent=[string][Math]::Round(100*[long]$item.amount/$total,1)}}
    $out.groupsByKind[$kind]=@{items=$items;pie=[bool]$pie}
   }
   if($p.statsGroup){
    $key=$p.statsGroup -replace '^category:',''
    TradePage $out @($rows|Where-Object { $_.kind -eq $p.statsKind -and $_.categoryId -eq $key }) $p.offset
   }
  }
  'assets' {
   $positive=[long]0;$debt=[long]0
   $out.assets=@(foreach($asset in $assets.Values){
    $value=[long]$asset.base
    foreach($entry in $all){
     if($entry.assetId -eq $asset.id){
      if($entry.kind -eq 'INCOME'){$value+=[long]$entry.amount}else{$value-=[long]$entry.amount}
     }
     if($entry.kind -eq 'TRANSFER' -and $entry.destinationId -eq $asset.id){$value+=[long]$entry.amount}
    }
    if($asset.include){if($value -ge 0){$positive+=$value}else{$debt-=$value}}
    $asset+@{balance=[string]$value}
   })
   $out.assetTotals=@{assets=[string]$positive;debt=[string]$debt;net=[string]($positive-$debt)}
  }
  'budgets' {
   $out.budgets=@(foreach($budget in $budgets.Values){
    $used=[long](Totals @($rows|Where-Object { !$budget.categoryId -or $_.categoryId -eq $budget.categoryId })).expense
    $budget+@{used=[string]$used;remaining=[string]([long]$budget.amount-$used)}
   })
  }
  'memos' { $out.memos=@($memos.Values|Where-Object { $_.day.StartsWith($p.month) }) }
  'favorites' { $out.favorites=@($favorites.Values) }
 }
 $out
}

function Record($p){
 $out=@{stamp='sample'}
 foreach($property in $p.PSObject.Properties){$out[$property.Name]=$property.Value}
 $out
}
function Api($path,$p){
 switch($path){
  '/api/session' { return @{ok=$true} }
  '/api/state' { return State $p }
  '/api/suggestions' {
   $term=[WildcardPattern]::Escape($p.query)
   return @{titles=@($trades.Values|ForEach-Object {$_.title}|Where-Object {$_ -like "*$term*"}|Select-Object -Unique -First 8)}
  }
  '/api/draft' {
   $source=if($p.mode -eq 'favorite'){$favorites[$p.id]}else{$trades[$p.id]}
   if(!$source){throw '예시 거래가 없습니다.'}
   $draft=$source.Clone()
   if($p.mode -in 'copy','favorite'){
    $draft.id=[guid]::NewGuid().ToString();$draft.Remove('stamp')
    if($p.mode -eq 'favorite'){$draft.favoriteId=$p.id}
   }
   return $draft
  }
  '/api/batch' {
   $items=@($p.rows|ForEach-Object {Record $_})
   foreach($item in $items){
    if(!$item.id -or !$item.day -or !$item.assetId -or !([long]$item.amount)){throw '예시 행의 날짜, 자산, 금액을 확인하세요.'}
   }
   $new=@($items|Where-Object {!$trades.ContainsKey($_.id)})
   foreach($item in $new){$trades[$item.id]=$item}
   return @{count=$items.Count;alreadySaved=($new.Count -eq 0)}
  }
  '/api/write' {
   $item=Record $p
   switch($p.action){
    'trade' {$item.photoCount=0;$trades[$p.id]=$item}
    'deleteTrade' {$trades.Remove($p.id)}
    'favoriteOn' {$favorites[$p.id]=$trades[$p.id]}
    'favoriteOff' {$favorites.Remove($p.id)}
    'budget' {$budgets[$p.id]=$item}
    'deleteBudget' {$budgets.Remove($p.id)}
    'memo' {$memos[$p.id]=$item}
    'deleteMemo' {$memos.Remove($p.id)}
    'asset' {
     $group=$groups|Where-Object id -eq $p.groupId|Select-Object -First 1
     $item.kind=$group.kind;$item.deleted=$false
     $item.base=[long]$assets[$p.id].base
     if($p.target){
      $old=(State ([pscustomobject]@{month=$month.ToString('yyyy-MM');view='assets'})).assets|Where-Object id -eq $p.id
      $item.base+=[long]$p.target-[long]$old.balance
     }
     $assets[$p.id]=$item
    }
    'archiveAsset' {$assets[$p.id].deleted=$true}
    'restoreAsset' {$assets[$p.id].deleted=$false}
    default {throw '미리보기에서 지원하지 않는 작업입니다.'}
   }
   return @{ok=$true}
  }
  default {throw '없는 미리보기 API입니다.'}
 }
}

function Respond($stream,$status,$type,[byte[]]$body){
 $crlf=[string][char]13+[char]10
 $headers=@("HTTP/1.1 $status","Content-Type: $type","Content-Length: $($body.Length)",'Cache-Control: no-store','Connection: close','X-Content-Type-Options: nosniff','','') -join $crlf
 $head=[Text.Encoding]::ASCII.GetBytes($headers)
 $stream.Write($head,0,$head.Length)
 $stream.Write($body,0,$body.Length)
}
function Request($client){
 $stream=$client.GetStream()
 $stream.ReadTimeout=1500
 $stream.WriteTimeout=2000
 $header=New-Object Text.StringBuilder
 do{
  $byte=$stream.ReadByte()
  if($byte -lt 0 -or $header.Length -ge 16384){return}
  [void]$header.Append([char]$byte)
  $n=$header.Length
 } until($n -ge 4 -and [int]$header[$n-4] -eq 13 -and [int]$header[$n-3] -eq 10 -and [int]$header[$n-2] -eq 13 -and [int]$header[$n-1] -eq 10)
 $lines=$header.ToString() -split "\r\n"
 $req=$lines[0] -split ' '
 if($req.Count -ne 3){return}
 $h=@{}
 foreach($line in $lines|Select-Object -Skip 1){
  $pair=$line -split ':',2
  if($pair.Count -eq 2){$h[$pair[0]]=$pair[1].Trim()}
 }
 $path=$req[1]
 if($h.Host -eq "127.0.0.1:$Port" -and $req[0] -eq 'GET' -and $files.ContainsKey($path)){
  $file=$files[$path]
  Respond $stream '200 OK' $file[1] ([IO.File]::ReadAllBytes((Join-Path $root $file[0])))
  return
 }
 if($h.Host -ne "127.0.0.1:$Port" -or !$path.StartsWith('/api/') -or $h['X-MoneyNote'] -ne '1' -or
    ($req[0] -eq 'POST' -and $h.Origin -ne $origin)){
  Respond $stream '404 Not Found' 'text/plain' ($utf8.GetBytes('Not found')); return
 }
 try{
  $p=$null
  if($req[0] -eq 'POST'){
   $size=[int]$h['Content-Length']
   if($size -lt 1 -or $size -gt 32768 -or $h.ContainsKey('Transfer-Encoding')){throw '요청 크기를 확인하세요.'}
   $bytes=New-Object byte[] $size
   $offset=0
   while($offset -lt $size){
    $n=$stream.Read($bytes,$offset,$size-$offset)
    if(!$n){throw '요청을 읽을 수 없습니다.'}
    $offset+=$n
   }
   $p=$utf8.GetString($bytes)|ConvertFrom-Json
  }elseif($path -ne '/api/session' -or $req[0] -ne 'GET'){throw '지원하지 않는 요청입니다.'}
  $payload=ConvertTo-Json -InputObject (Api $path $p) -Depth 12 -Compress
  Respond $stream '200 OK' 'application/json; charset=utf-8' ($utf8.GetBytes($payload))
 }catch{
  Respond $stream '400 Bad Request' 'application/json; charset=utf-8' ($utf8.GetBytes((ConvertTo-Json @{error=$_.Exception.Message} -Compress)))
 }
}
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,$Port)
try{
 $listener.Start()
 Write-Host "MONEYNOTE preview: $origin/"
 Write-Host 'Sample data only. Ctrl+C stops the preview.'
 while($true){
  if(!$listener.Pending()){Start-Sleep -Milliseconds 50;continue}
  $client=$listener.AcceptTcpClient()
  try{Request $client}catch [IO.IOException] {}finally{$client.Close()}
 }
}finally{$listener.Stop()}
