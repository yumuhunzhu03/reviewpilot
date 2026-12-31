package com.yumu.reviewpilot.github;

public record GitHubPullRequest(
        String repositoryFullName,
        int number,
        String url,
        String title,
        String state,
        String headSha,
        String baseSha,
        String diffText, boolean draft
) {
    public GitHubPullRequest(String repositoryFullName,int number,String url,String title,String state,String headSha,String baseSha,String diffText){
        this(repositoryFullName,number,url,title,state,headSha,baseSha,diffText,false);
    }
}
