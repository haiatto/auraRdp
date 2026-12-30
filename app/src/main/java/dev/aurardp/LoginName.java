package dev.aurardp;

/** Parse the user field only. Never normalize the password. */
record LoginName(String domain, String user) {
    static final String MICROSOFT = "MicrosoftAccount";
    static LoginName parse(String typed, boolean microsoft) {
        String value = typed.trim().replace('¥','\\').replace('￥','\\').replace('＼','\\');
        int sep = value.indexOf('\\');
        String domain = sep < 0 ? "" : value.substring(0,sep).trim();
        String account = value.substring(sep+1).trim();
        if (account.isEmpty() || account.indexOf('\\') >= 0 || (sep >= 0 && domain.isEmpty()))
            throw new IllegalArgumentException("ユーザー名 または ドメイン\\ユーザー名 を入力");
        if (microsoft) {
            if (!domain.isEmpty() && !domain.equalsIgnoreCase(MICROSOFT))
                throw new IllegalArgumentException("別のドメインを使う場合は Microsoft アカウントのチェックを外してください");
            int at = account.indexOf('@');
            if (at < 1 || at != account.lastIndexOf('@') || at == account.length()-1 || account.contains(" "))
                throw new IllegalArgumentException("Microsoft アカウントのメールアドレスを入力");
            domain = MICROSOFT;
        }
        return new LoginName(domain,account);
    }
}
