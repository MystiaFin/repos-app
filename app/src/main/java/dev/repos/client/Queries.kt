package dev.repos.client

/**
 * The questions that only GitHub's GraphQL address can answer: discussions, pinned repos, contributions and reactions.
 * Fields are renamed to what the REST answers call them, so that the same rows can show both.
 */
object Queries {
    private const val PERSON = "login avatar_url: avatarUrl"
    private const val POST = "node_id: id id: databaseId body body_html: bodyHTML created_at: createdAt user: author { $PERSON } upvoteCount viewerHasUpvoted viewerCanUpvote " +
        "viewerCanUpdate viewerCanDelete viewerCanReact reactionGroups { content viewerHasReacted reactors { totalCount } }"
    private const val COMMENT = "$POST isAnswer isMinimized minimizedReason deletedAt viewerCanMarkAsAnswer viewerCanUnmarkAsAnswer"
    private const val ROW = "number title closed isAnswered upvoteCount updated_at: updatedAt user: author { $PERSON } category { name } comments { totalCount } repository { full_name: nameWithOwner }"
    private const val PAGE = "pageInfo { hasNextPage endCursor }"
    private const val PINNED = "pinnedItems(first: 6, types: [REPOSITORY]) { nodes { ... on Repository { id: databaseId name full_name: nameWithOwner description private: isPrivate archived: isArchived " +
        "stargazers_count: stargazerCount pushed_at: pushedAt owner { $PERSON } primaryLanguage { name } defaultBranchRef { name } } } }"

    const val DISCUSSIONS = "query(\$owner: String!, \$name: String!, \$states: [DiscussionState!], \$category: ID, \$after: String) { repository(owner: \$owner, name: \$name) { " +
        "discussions(first: ${Pages.SIZE}, after: \$after, states: \$states, categoryId: \$category, orderBy: {field: UPDATED_AT, direction: DESC}) { $PAGE nodes { $ROW } } } }"

    const val FIND_DISCUSSIONS = "query(\$words: String!, \$after: String) { search(type: DISCUSSION, query: \$words, first: ${Pages.SIZE}, after: \$after) { $PAGE nodes { ... on Discussion { $ROW } } } }"

    const val CATEGORIES = "query(\$owner: String!, \$name: String!) { repository(owner: \$owner, name: \$name) { id discussionCategories(first: 25) { nodes { id name } } } }"

    const val DISCUSSION = "query(\$owner: String!, \$name: String!, \$number: Int!, \$after: String) { repository(owner: \$owner, name: \$name) { discussion(number: \$number) { " +
        "$POST number title closed locked isAnswered viewerCanClose viewerCanReopen category { name } labels(first: 10) { nodes { name } } " +
        "poll { question totalVoteCount viewerCanVote options(first: 20) { nodes { id option totalVoteCount viewerHasVoted } } } " +
        "comments(first: 50, after: \$after) { totalCount $PAGE nodes { $COMMENT replies(first: 100) { totalCount nodes { $COMMENT } } } } } } }"

    const val USER = "query(\$login: String!) { user(login: \$login) { status { message } starredRepositories { totalCount } $PINNED " +
        "contributionsCollection { contributionCalendar { totalContributions weeks { contributionDays { weekday contributionLevel } } } } } }"

    const val LANGUAGES = "query(\$owner: String!, \$name: String!) { repository(owner: \$owner, name: \$name) { languages(first: 20, orderBy: {field: SIZE, direction: DESC}) { totalSize edges { size node { name color } } } } }"

    const val ORGANIZATION = "query(\$login: String!) { organization(login: \$login) { $PINNED } }"

    const val MY_REACTIONS = "query(\$id: ID!) { node(id: \$id) { ... on Reactable { reactionGroups { content viewerHasReacted } } } }"

    const val NEW_DISCUSSION = "mutation(\$repo: ID!, \$category: ID!, \$title: String!, \$body: String!) { " +
        "createDiscussion(input: {repositoryId: \$repo, categoryId: \$category, title: \$title, body: \$body}) { discussion { number } } }"
    const val EDIT_DISCUSSION = "mutation(\$id: ID!, \$title: String!, \$body: String!) { updateDiscussion(input: {discussionId: \$id, title: \$title, body: \$body}) { clientMutationId } }"
    const val CLOSE_DISCUSSION = "mutation(\$id: ID!, \$reason: DiscussionCloseReason!) { closeDiscussion(input: {discussionId: \$id, reason: \$reason}) { clientMutationId } }"
    const val REOPEN_DISCUSSION = "mutation(\$id: ID!) { reopenDiscussion(input: {discussionId: \$id}) { clientMutationId } }"
    const val DELETE_DISCUSSION = "mutation(\$id: ID!) { deleteDiscussion(input: {id: \$id}) { clientMutationId } }"
    const val VOTE = "mutation(\$id: ID!) { addDiscussionPollVote(input: {pollOptionId: \$id}) { clientMutationId } }"

    const val ADD_COMMENT = "mutation(\$discussion: ID!, \$body: String!, \$reply: ID) { addDiscussionComment(input: {discussionId: \$discussion, body: \$body, replyToId: \$reply}) { clientMutationId } }"
    const val EDIT_COMMENT = "mutation(\$id: ID!, \$body: String!) { updateDiscussionComment(input: {commentId: \$id, body: \$body}) { clientMutationId } }"
    const val DELETE_COMMENT = "mutation(\$id: ID!) { deleteDiscussionComment(input: {id: \$id}) { clientMutationId } }"
    const val MARK_ANSWER = "mutation(\$id: ID!) { markDiscussionCommentAsAnswer(input: {id: \$id}) { clientMutationId } }"
    const val UNMARK_ANSWER = "mutation(\$id: ID!) { unmarkDiscussionCommentAsAnswer(input: {id: \$id}) { clientMutationId } }"

    const val ADD_UPVOTE = "mutation(\$id: ID!) { addUpvote(input: {subjectId: \$id}) { clientMutationId } }"
    const val REMOVE_UPVOTE = "mutation(\$id: ID!) { removeUpvote(input: {subjectId: \$id}) { clientMutationId } }"
    const val ADD_REACTION = "mutation(\$id: ID!, \$content: ReactionContent!) { addReaction(input: {subjectId: \$id, content: \$content}) { clientMutationId } }"
    const val REMOVE_REACTION = "mutation(\$id: ID!, \$content: ReactionContent!) { removeReaction(input: {subjectId: \$id, content: \$content}) { clientMutationId } }"

    const val SET_DISCUSSIONS = "mutation(\$id: ID!, \$on: Boolean!) { updateRepository(input: {repositoryId: \$id, hasDiscussionsEnabled: \$on}) { clientMutationId } }"
}
